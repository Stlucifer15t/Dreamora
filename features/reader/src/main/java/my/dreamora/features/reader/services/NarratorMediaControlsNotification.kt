package my.dreamora.features.reader.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.core.graphics.drawable.toBitmap
import coil3.SingletonImageLoader
import coil3.asDrawable
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import my.dreamora.core.AppFileResolver
import my.dreamora.core.utils.refererFor
import my.dreamora.features.reader.ReaderActivity
import my.dreamora.features.reader.manager.ReaderSession
import my.dreamora.reader.R
import my.dreamora.text_to_speech.Utterance
import timber.log.Timber
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException

internal class NarratorMediaControlsNotification @Inject constructor(
    @ApplicationContext private val context: Context,
    private val appFileResolver: AppFileResolver,
) {
    private val notificationManager = checkNotNull(context.getSystemService(NotificationManager::class.java))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val artwork = mutableStateOf<Bitmap?>(null)
    private val defaultArtwork by lazy { BitmapFactory.decodeResource(context.resources, R.drawable.ic_logo) }
    private var observation: Job? = null
    private var binding: Binding? = null

    private class Binding(
        val reader: ReaderSession,
        val id: Int,
        val session: MediaSession,
        val callback: NarratorMediaControlsCallback,
        val intents: Map<NarratorAction, PendingIntent>,
    ) {
        var rendered: NowReading? = null
        var openReader: PendingIntent? = null
    }

    private data class NowReading(
        val title: String,
        val book: String?,
        val chapterUrl: String,
        val chapterNumber: Int?,
        val chapterCount: Int?,
        val transport: NarratorTransport,
        val cover: Bitmap?,
    )

    val reader: ReaderSession? get() = binding?.reader

    fun bind(reader: ReaderSession, callback: NarratorMediaControlsCallback): Notification {
        unbind()
        createChannel()
        val id = nextSessionId.incrementAndGet()
        val session = MediaSession(context, "Dreamora narration").apply {
            setCallback(callback)
            setPlaybackToLocal(narrationAudioAttributes)
        }
        val buttons = NarratorAction.entries.associateWith { action ->
            PendingIntent.getService(
                context, id, Intent(context, NarratorMediaControlsService::class.java)
                    .setAction(action.intentAction).putExtra(EXTRA_SESSION_ID, id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        val bound = Binding(reader, id, session, callback, buttons)
        binding = bound
        // Android 13+ builds its media card from the session. Set both metadata and playback
        // state before exposing the token; even the initial buffering frame has a title.
        return render(bound, nowReading(reader)).also { session.isActive = true }
    }

    fun observeUpdates(onPlayingChanged: (Boolean) -> Unit, onNotificationChanged: (Notification) -> Unit) {
        val bound = binding ?: return
        observation?.cancel()
        observation = scope.launch {
            launch {
                snapshotFlow { bound.reader.bookCoverUrl }.collectLatest { url ->
                    artwork.value = loadCover(url, bound.reader.bookUrl)
                }
            }
            launch {
                snapshotFlow { bound.reader.readerTextToSpeech.state.isPlaying.value }.collect(onPlayingChanged)
            }
            snapshotFlow { nowReading(bound.reader) }.collect { state ->
                if (state != bound.rendered) onNotificationChanged(render(bound, state))
            }
        }
    }

    fun handleIntent(intent: Intent, reader: ReaderSession?) {
        val bound = binding ?: return
        // Ignore a button queued by an earlier book/session after the reader has changed.
        if (bound.reader !== reader || intent.getIntExtra(EXTRA_SESSION_ID, -1) != bound.id) return
        NarratorAction.entries.firstOrNull { it.intentAction == intent.action }?.let(bound.callback::dispatch)
    }

    fun unbind() {
        observation?.cancel()
        observation = null
        binding?.let { bound ->
            bound.session.isActive = false
            bound.session.release()
            bound.intents.values.forEach(PendingIntent::cancel)
            bound.openReader?.cancel()
        }
        binding = null
        artwork.value = null
    }

    fun close() {
        unbind()
        scope.cancel()
    }

    fun temporaryNotification(): Notification {
        createChannel()
        return notificationBuilder().setContentTitle(context.getString(R.string.narration_title)).build()
    }

    private fun createChannel() {
        // Keep the existing channel so updates respect a user's visibility and alert settings.
        notificationManager.createNotificationChannel(NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_name_reader_narrator),
            NotificationManager.IMPORTANCE_LOW,
        ).apply { lockscreenVisibility = Notification.VISIBILITY_PUBLIC })
    }

    private fun nowReading(reader: ReaderSession): NowReading {
        val tts = reader.readerTextToSpeech
        val item = tts.currentTextPlaying.value
        val stats = reader.speakerStats.value
        val chapterUrl = item.itemPos.chapterUrl.ifBlank { reader.currentChapter.chapterUrl }
        val chapterTitle = stats?.chapterTitle?.takeIf(String::isNotBlank)
            ?: reader.readerChaptersLoader.chaptersStats[chapterUrl]?.chapter?.title?.takeIf(String::isNotBlank)
        val book = reader.bookTitle?.takeIf(String::isNotBlank)
        return NowReading(
            title = chapterTitle ?: book ?: context.getString(R.string.narration_title),
            book = book.takeIf { chapterTitle != null && book != chapterTitle },
            chapterUrl = chapterUrl,
            chapterNumber = stats?.chapterIndex?.plus(1),
            chapterCount = stats?.chapterCount,
            transport = NarratorTransport(
                playing = tts.state.isPlaying.value,
                loading = tts.state.isLoadingChapter.value || item.playState != Utterance.PlayState.PLAYING,
                hasPassage = tts.state.isThereActiveItem.value,
            ),
            cover = artwork.value ?: defaultArtwork,
        )
    }

    private fun render(bound: Binding, state: NowReading): Notification {
        val previous = bound.rendered
        if (previous == null || previous.title != state.title || previous.book != state.book || previous.cover != state.cover) {
            bound.session.setMetadata(MediaMetadata.Builder().apply {
                putString(MediaMetadata.METADATA_KEY_TITLE, state.title)
                putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, state.title)
                state.book?.let {
                    putString(MediaMetadata.METADATA_KEY_ARTIST, it)
                    putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, it)
                }
                state.cover?.let { putBitmap(MediaMetadata.METADATA_KEY_ART, it) }
            }.build())
        }
        if (previous?.transport != state.transport) {
            bound.session.setPlaybackState(PlaybackState.Builder()
                .setActions(state.transport.sessionActions)
                .setState(state.transport.sessionState, PlaybackState.PLAYBACK_POSITION_UNKNOWN, state.transport.speed)
                .addCustomAction(NarratorAction.Stop.intentAction, context.getString(R.string.narration_stop),
                    R.drawable.ic_media_control_stop)
                .build())
        }
        if (bound.openReader == null || previous?.chapterUrl != state.chapterUrl) {
            val intent = ReaderActivity.IntentData(context, bound.reader.bookUrl, state.chapterUrl, scrollToSpeakingItem = true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            bound.openReader = PendingIntent.getActivity(context, bound.id, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            bound.session.setSessionActivity(bound.openReader)
        }
        bound.rendered = state
        return notificationBuilder().apply {
            setContentTitle(state.title)
            setContentText(state.book)
            setLargeIcon(state.cover)
            setContentIntent(bound.openReader)
            setDeleteIntent(bound.intents.getValue(NarratorAction.Stop))
            setOngoing(state.transport.playing)
            if (state.chapterNumber != null && state.chapterCount != null && state.chapterCount > 0) {
                setSubText(context.getString(R.string.chapter_x_over_n, state.chapterNumber, state.chapterCount))
            }
            for (action in state.transport.notificationActions) {
                addAction(Notification.Action.Builder(
                    Icon.createWithResource(context, action.iconRes),
                    context.getString(action.labelRes),
                    bound.intents.getValue(action),
                ).build())
            }
            setStyle(Notification.MediaStyle()
                .setMediaSession(bound.session.sessionToken)
                .setShowActionsInCompactView(*state.transport.compactActionIndices))
        }.build()
    }

    private fun notificationBuilder() = Notification.Builder(context, CHANNEL_ID).apply {
        setSmallIcon(R.drawable.ic_media_control_play)
        setCategory(Notification.CATEGORY_TRANSPORT)
        setVisibility(Notification.VISIBILITY_PUBLIC)
        setShowWhen(false)
        setOnlyAlertOnce(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
    }

    private suspend fun loadCover(url: String?, bookUrl: String): Bitmap? {
        if (url.isNullOrBlank()) return null
        return withContext(Dispatchers.IO) {
            try {
                val image = appFileResolver.resolvedBookImagePath(bookUrl, url, isCover = true)
                val referer = (image as? String)?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                    ?.let(::refererFor)
                val request = ImageRequest.Builder(context).data(image).size(256, 256).apply {
                    if (referer != null) httpHeaders(NetworkHeaders.Builder().set("Referer", referer).build())
                }.build()
                val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult
                result?.image?.asDrawable(context.resources)?.toBitmap()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.d(error, "Could not load narration cover")
                null
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "Reader narrator v2"
        private const val EXTRA_SESSION_ID = "narration_session"
        val NOTIFICATION_ID: Int = CHANNEL_ID.hashCode()
        private val nextSessionId = AtomicInteger()
    }
}

internal val narrationAudioAttributes: AudioAttributes
    get() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
