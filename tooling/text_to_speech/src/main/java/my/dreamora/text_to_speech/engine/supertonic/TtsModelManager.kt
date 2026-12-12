package my.dreamora.text_to_speech.engine.supertonic

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import my.dreamora.text_to_speech.engine.TtsEngineException
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Stores each pinned model in app-private storage. Only verified files are promoted from .part. */
class TtsModelManager(
    private val rootDir: File,
    private val downloader: Downloader,
) {
    private val fileLock = Mutex()

    fun interface Downloader {
        suspend fun download(url: String, partial: File, size: Long, onProgress: (Long) -> Unit)
    }

    fun modelDir(spec: TtsModelSpec): File = File(rootDir, "${spec.versionKey}-${spec.revision}")

    fun isModelComplete(spec: TtsModelSpec): Boolean =
        readyFile(spec).isFile && spec.files.all { File(modelDir(spec), it.name).length() == it.sizeBytes }

    suspend fun verifyIntegrity(spec: TtsModelSpec): Boolean = withContext(Dispatchers.IO) {
        fileLock.withLock {
            isModelComplete(spec) && spec.files.all { it.matches(File(modelDir(spec), it.name)) }
        }
    }

    suspend fun bytesStored(spec: TtsModelSpec): Long = withContext(Dispatchers.IO) {
        spec.files.sumOf { asset ->
            val dir = modelDir(spec)
            (File(dir, asset.name).length() + File(dir, "${asset.name}.part").length())
                .coerceAtMost(asset.sizeBytes)
        }
    }

    suspend fun availableBytes(): Long = withContext(Dispatchers.IO) {
        (rootDir.takeIf(File::isDirectory) ?: rootDir.parentFile)?.usableSpace ?: 0L
    }

    suspend fun deleteModel(spec: TtsModelSpec): Boolean = withContext(Dispatchers.IO) {
        fileLock.withLock {
            readyFile(spec).delete()
            modelDir(spec).deleteRecursively()
        }
    }

    /** Returns the installed directory. Cancellation retains verified and partial files for retry. */
    suspend fun downloadModel(spec: TtsModelSpec, onProgress: (Long) -> Unit = {}): File =
        withContext(Dispatchers.IO) {
            fileLock.withLock {
                val dir = modelDir(spec)
                if (isModelComplete(spec)) return@withLock dir
                if (!dir.mkdirs() && !dir.isDirectory) throw IOException("Could not create the model folder")
                readyFile(spec).delete()

                var verifiedBytes = 0L
                for (asset in spec.files) {
                    ensureActive()
                    val target = File(dir, asset.name)
                    if (!asset.matches(target)) {
                        if (target.exists() && !target.delete()) throw IOException("Could not replace ${asset.name}")
                        val partial = File(dir, "${asset.name}.part")
                        installFile(spec, asset, partial, target) { onProgress(verifiedBytes + it) }
                    }
                    verifiedBytes += asset.sizeBytes
                    onProgress(verifiedBytes)
                }
                readyFile(spec).writeText(spec.revision)
                dir
            }
        }

    private suspend fun installFile(
        spec: TtsModelSpec,
        asset: TtsModelFile,
        partial: File,
        target: File,
        onProgress: (Long) -> Unit,
    ) {
        repeat(2) {
            if (partial.length() !in 0..asset.sizeBytes) partial.delete()
            if (partial.length() < asset.sizeBytes) {
                val bytesNeeded = asset.sizeBytes - partial.length()
                if (availableBytes() < bytesNeeded + STORAGE_HEADROOM_BYTES) {
                    throw TtsEngineException.InsufficientStorage("Not enough space to finish the model download")
                }
                downloader.download(SupertonicModels.resolveUrl(spec, asset.remotePath), partial, asset.sizeBytes, onProgress)
            }
            // A short response is resumable. Preserve it instead of starting again from zero.
            if (partial.length() < asset.sizeBytes) throw IOException("Incomplete download for ${asset.name}")
            if (asset.matches(partial)) {
                Files.move(partial.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                return
            }
            if (!partial.delete()) throw IOException("Could not discard invalid ${asset.name}")
        }
        throw TtsEngineException.ModelCorrupt("Checksum mismatch for ${asset.name}")
    }

    private fun readyFile(spec: TtsModelSpec): File = File(modelDir(spec), ".verified")

    private suspend fun TtsModelFile.matches(file: File): Boolean {
        if (!file.isFile || file.length() != sizeBytes) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                coroutineContext.ensureActive()
                val count = input.read(buffer)
                if (count == -1) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == sha256
    }

    companion object {
        const val STORAGE_HEADROOM_BYTES = 16L * 1024 * 1024
        private val contentRange = Regex("bytes (\\d+)-(\\d+)/(\\d+)")

        fun okHttpDownloader(client: OkHttpClient): Downloader = Downloader { url, partial, size, onProgress ->
            coroutineScope {
                val offset = partial.length()
                val request = Request.Builder().url(url).header("Accept-Encoding", "identity").apply {
                    if (offset > 0) header("Range", "bytes=$offset-")
                }.build()
                val call = client.newCall(request)
                val cancelCall = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        call.cancel()
                    }
                }
                try {
                    withContext(Dispatchers.IO) {
                        call.execute().use { response ->
                            val start = when (response.code) {
                                200 -> 0L // CDN ignored Range; overwrite the partial file.
                                206 -> {
                                    val range = contentRange.matchEntire(response.header("Content-Range").orEmpty())
                                    if (range == null || range.groupValues[1].toLongOrNull() != offset ||
                                        range.groupValues[2].toLongOrNull() != size - 1 ||
                                        range.groupValues[3].toLongOrNull() != size
                                    ) throw IOException("Unexpected byte range")
                                    offset
                                }
                                else -> throw IOException("Model server returned HTTP ${response.code}")
                            }
                            val length = response.body.contentLength()
                            if (length >= 0 && length != size - start) throw IOException("Unexpected file length")
                            RandomAccessFile(partial, "rw").use { output ->
                                output.setLength(start)
                                output.seek(start)
                                response.body.byteStream().use { input ->
                                    val buffer = ByteArray(64 * 1024)
                                    var written = start
                                    onProgress(written)
                                    while (true) {
                                        ensureActive()
                                        val count = input.read(buffer)
                                        if (count == -1) break
                                        if (written + count > size) throw IOException("Model response exceeded the pinned size")
                                        output.write(buffer, 0, count)
                                        written += count
                                        onProgress(written)
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    cancelCall.cancel()
                }
            }
        }
    }
}
