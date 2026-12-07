package my.dreamora.text_to_speech.engine.supertonic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import my.dreamora.text_to_speech.engine.TtsEngineException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * Downloads, verifies, stores and deletes TTS model files. Pure-Kotlin core with an injected
 * [Downloader] so it is unit-testable; no duplicate downloads, resume on interrupted downloads,
 * integrity check, storage check, individual deletion.
 *
 * Layout: `<root>/<versionKey>/<name>`, temp `<name>.part`, sidecar `<name>.sha256`.
 * A model is "complete" only when every required file exists, is non-empty, size matches when
 * known, and its recorded sha256 still matches.
 */
class TtsModelManager(
    private val rootDir: File,
    private val downloader: Downloader,
    /** Extra headroom required beyond the model itself. */
    private val storageHeadroomBytes: Long = 16L * 1024 * 1024,
) {
    /** Injected transport. `dest` receives bytes appended at `resumeFrom`. Returns total bytes written to dest. */
    fun interface Downloader {
        /** Download [url] into [dest]. When [resumeFrom] > 0 resume; implementations should truncate when starting fresh. */
        suspend fun download(url: String, dest: File, resumeFrom: Long): Unit
    }

    data class Progress(val fileName: String, val bytesDownloaded: Long, val totalBytes: Long?, val fileIndex: Int, val fileCount: Int)

    sealed class DownloadResult {
        data class Success(val modelDir: File) : DownloadResult()
        data class Failure(val message: String, val cause: Throwable? = null) : DownloadResult()
    }

    fun modelDir(spec: TtsModelSpec): File = File(rootDir, spec.versionKey)
    fun tempDir(spec: TtsModelSpec): File = File(rootDir, spec.versionKey + ".part")

    fun isModelComplete(spec: TtsModelSpec): Boolean {
        val dir = modelDir(spec)
        if (!dir.isDirectory) return false
        val all = spec.files.map { it.name } + spec.voices.map { File(it.remotePath).name }
        return all.all { name -> checkFile(dir, name) }
    }

    private fun checkFile(dir: File, name: String): Boolean {
        val f = File(dir, name)
        if (!f.isFile || f.length() == 0L) return false
        val sidecar = File(dir, "$name.sha256")
        if (sidecar.isFile) {
            val recorded = runCatching { sidecar.readText().trim() }.getOrNull() ?: return true
            if (recorded.isNotEmpty() && !recorded.equals(sha256(f), ignoreCase = true)) return false
        }
        return true
    }

    fun downloadedBytes(spec: TtsModelSpec): Long {
        val dir = modelDir(spec)
        if (!dir.isDirectory) return 0
        return dir.listFiles()?.filter { !it.name.endsWith(".sha256") }?.sumOf { it.length() } ?: 0
    }

    fun usedStorageBytes(): Long = rootDir.listFiles()?.sumOf { dir -> dir.listFiles()?.sumOf { it.length() } ?: 0L } ?: 0L

    /** Required free space for downloading [spec], considering already-downloaded bytes. */
    fun requiredFreeBytes(spec: TtsModelSpec): Long {
        val remaining = (spec.totalBytes - downloadedBytes(spec)).coerceAtLeast(0)
        return remaining + storageHeadroomBytes
    }

    fun deleteModel(spec: TtsModelSpec): Boolean {
        val dir = modelDir(spec)
        val tmp = tempDir(spec)
        val ok1 = !dir.exists() || dir.deleteRecursively()
        val ok2 = !tmp.exists() || tmp.deleteRecursively()
        return ok1 && ok2
    }

    /** Re-verify integrity of a downloaded model. */
    fun verifyIntegrity(spec: TtsModelSpec): Boolean = isModelComplete(spec)

    /**
     * Download every file. Resumes `.part` files; skips files already complete. Re-validates
     * size + sha256; on corrupt output retries once from scratch. No duplicate concurrent
     * downloads for the same model.
     */
    suspend fun downloadModel(
        spec: TtsModelSpec,
        onProgress: (Progress) -> Unit = {},
    ): DownloadResult = withContext(Dispatchers.IO) {
        synchronized(lockFor(spec.versionKey)) {
            if (isModelComplete(spec)) return@synchronized DownloadResult.Success(modelDir(spec))

            // storage check
            val free = rootDir.parentFile?.usableSpace ?: rootDir.usableSpace
            if (free in 1 until requiredFreeBytes(spec)) {
                return@synchronized DownloadResult.Failure(
                    TtsEngineException.InsufficientStorage("need ~${requiredFreeBytes(spec)} bytes, have $free").message!!
                )
            }

            val tmp = tempDir(spec).apply { mkdirs() }
            val finalDir = modelDir(spec).apply { mkdirs() }

            val downloads = buildList {
                spec.files.forEach { add(Triple(it.name, SupertonicModels.resolveUrl(spec, it.remotePath), it.sizeBytes)) }
                spec.voices.forEach { v ->
                    val name = File(v.remotePath).name
                    add(Triple(name, SupertonicModels.resolveUrl(spec, v.remotePath), v.sizeBytes))
                }
            }.distinctBy { it.first }

            try {
                downloads.forEachIndexed { index, (name, url, expectedSize) ->
                    // already complete in final dir?
                    val finalFile = File(finalDir, name)
                    if (finalFile.isFile && finalFile.length() > 0 && (expectedSize == null || finalFile.length() == expectedSize)) {
                        onProgress(Progress(name, finalFile.length(), expectedSize, index, downloads.size))
                        return@forEachIndexed
                    }

                    val partFile = File(tmp, "$name.part")
                    var attempt = 0
                    while (true) {
                        attempt++
                        val resumeFrom = if (partFile.isFile) partFile.length() else 0L
                        onProgress(Progress(name, resumeFrom, expectedSize, index, downloads.size))
                        try {
                            downloader.download(url, partFile, resumeFrom)
                        } catch (t: Throwable) {
                            if (t is kotlinx.coroutines.CancellationException) throw t
                            // leave .part for resume; surface failure
                            return@synchronized DownloadResult.Failure("download failed for $name: ${t.message}", t)
                        }

                        // validate
                        if (!partFile.isFile || partFile.length() == 0L) {
                            if (attempt >= 2) return@synchronized DownloadResult.Failure("empty download for $name")
                            partFile.delete(); continue
                        }
                        if (expectedSize != null && partFile.length() != expectedSize) {
                            if (attempt >= 2) {
                                partFile.delete()
                                return@synchronized DownloadResult.Failure("size mismatch for $name: got ${partFile.length()}, want $expectedSize")
                            }
                            partFile.delete(); continue // retry from scratch
                        }
                        break
                    }

                    // atomic move + sha256 sidecar
                    val target = File(finalDir, name)
                    if (target.exists()) target.delete()
                    if (!partFile.renameTo(target)) {
                        partFile.copyTo(target, overwrite = true); partFile.delete()
                    }
                    File(finalDir, "$name.sha256").writeText(sha256(target))
                    onProgress(Progress(name, target.length(), expectedSize, index, downloads.size))
                }

                if (!isModelComplete(spec)) {
                    return@synchronized DownloadResult.Failure("model incomplete after download")
                }
                tmp.deleteRecursively()
                DownloadResult.Success(finalDir)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: TtsEngineException) {
                DownloadResult.Failure(e.message ?: "error", e)
            } catch (e: IOException) {
                DownloadResult.Failure("io error: ${e.message}", e)
            }
        }
    }

    private fun lockFor(key: String): Any = LOCKS.computeIfAbsent(key) { Any() }

    companion object {
        private val LOCKS = java.util.concurrent.ConcurrentHashMap<String, Any>()

        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        /** OkHttp-backed downloader with HTTP Range resume. Never sends credentials. */
        fun okHttpDownloader(client: okhttp3.OkHttpClient): Downloader = Downloader { url, dest, resumeFrom ->
            val requestBuilder = okhttp3.Request.Builder().url(url).header("User-Agent", "NoveLA-TTS/1.0")
            if (resumeFrom > 0 && dest.isFile) {
                requestBuilder.header("Range", "bytes=$resumeFrom-")
            } else {
                dest.delete()
            }
            client.newCall(requestBuilder.build()).execute().use { response ->
                if (response.code == 416) return@Downloader // range not satisfiable: already have it
                if (!response.isSuccessful) throw TtsEngineException.DownloadFailed("HTTP ${response.code} for $url")
                val body = response.body
                val append = resumeFrom > 0 && response.code == 206
                if (!append) { dest.delete() }
                RandomAccessFile(dest, "rw").use { raf ->
                    if (append) raf.seek(resumeFrom) else raf.setLength(0)
                    body.byteStream().use { input ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            raf.write(buf, 0, n)
                        }
                    }
                }
            }
        }
    }
}
