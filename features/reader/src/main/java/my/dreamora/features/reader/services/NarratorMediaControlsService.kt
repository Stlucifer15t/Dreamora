package my.dreamora.features.reader.services

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import my.dreamora.features.reader.features.ReaderTextToSpeech
import my.dreamora.features.reader.manager.ReaderManager
import my.dreamora.features.reader.manager.ReaderSession
import timber.log.Timber
import javax.inject.Inject

@AndroidEntryPoint
internal class NarratorMediaControlsService : Service() {
    @Inject lateinit var narratorNotification: NarratorMediaControlsNotification
    @Inject lateinit var readerManager: ReaderManager

    private val audioManager by lazy { checkNotNull(getSystemService(AudioManager::class.java)) }
    private var focusRequest: AudioFocusRequest? = null
    private var hasFocus = false
    private var waitingForFocus = false

    private val currentReader: ReaderSession?
        get() = narratorNotification.reader?.takeIf { it === readerManager.session }

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != AudioManager.ACTION_AUDIO_BECOMING_NOISY) return
            currentReader?.readerTextToSpeech?.pauseForSystem(resumeAfterFocus = false)
            abandonAudioFocus()
        }
    }

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(
            this, becomingNoisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SHOW) {
            val reader = readerManager.session?.takeIf { it.readerTextToSpeech.isActive.value }
            if (reader == null) {
                // A fast stop or book switch can beat a queued startForegroundService call.
                if (narratorNotification.reader == null) showInForeground(narratorNotification.temporaryNotification())
                stopSelf(startId)
            } else if (narratorNotification.reader !== reader) {
                abandonAudioFocus()
                val callback = NarratorMediaControlsCallback(
                    reader = reader.readerTextToSpeech,
                    isCurrent = { currentReader === reader },
                    onUserPaused = ::abandonAudioFocus,
                    onStopped = { stopNarration(reader) },
                )
                showInForeground(narratorNotification.bind(reader, callback))
                narratorNotification.observeUpdates(::onPlayingChanged, ::updateNotification)
            }
        } else if (intent != null && currentReader != null) {
            narratorNotification.handleIntent(intent, currentReader)
        } else {
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun showInForeground(notification: Notification) {
        ServiceCompat.startForeground(
            this, NarratorMediaControlsNotification.NOTIFICATION_ID, notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
    }

    @SuppressLint("MissingPermission") // Media-session notifications are exempt from POST_NOTIFICATIONS.
    private fun updateNotification(notification: Notification) {
        if (currentReader != null) {
            getSystemService(NotificationManager::class.java)?.notify(NarratorMediaControlsNotification.NOTIFICATION_ID, notification)
        }
    }

    private fun stopNarration(reader: ReaderSession) {
        if (currentReader !== reader) return
        narratorNotification.unbind()
        abandonAudioFocus()
        reader.readerTextToSpeech.state.setPlaying(false)
        reader.readerTextToSpeech.clearActiveItemState()
        readerManager.closeNarrationIfDetached(reader)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun onPlayingChanged(playing: Boolean) {
        val speaker = currentReader?.readerTextToSpeech ?: return
        if (playing) requestAudioFocus(speaker)
        else if (!waitingForFocus || !ReaderTextToSpeech.pausedBySystem) abandonAudioFocus()
    }

    private fun requestAudioFocus(speaker: ReaderTextToSpeech) {
        if (hasFocus) return
        if (waitingForFocus) {
            speaker.pauseForSystem(resumeAfterFocus = true)
            return
        }
        lateinit var request: AudioFocusRequest
        request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(narrationAudioAttributes)
            .setAcceptsDelayedFocusGain(true)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { change ->
                if (focusRequest === request) onAudioFocusChanged(change)
            }
            .build()
        focusRequest = request
        when (audioManager.requestAudioFocus(request)) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> hasFocus = true
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> {
                waitingForFocus = true
                speaker.pauseForSystem(resumeAfterFocus = true)
            }
            else -> {
                abandonAudioFocus()
                speaker.pauseForSystem(resumeAfterFocus = false)
            }
        }
    }

    private fun onAudioFocusChanged(change: Int) {
        val speaker = currentReader?.readerTextToSpeech ?: return
        if (focusRequest == null) return
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                val shouldResume = waitingForFocus && ReaderTextToSpeech.pausedBySystem && !ReaderTextToSpeech.userPaused
                waitingForFocus = false
                hasFocus = true
                if (shouldResume) speaker.state.setPlaying(true)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                hasFocus = false
                waitingForFocus = waitingForFocus || speaker.state.isPlaying.value
                speaker.pauseForSystem(resumeAfterFocus = waitingForFocus)
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                speaker.pauseForSystem(resumeAfterFocus = false)
                abandonAudioFocus()
            }
        }
    }

    private fun abandonAudioFocus() {
        val request = focusRequest
        focusRequest = null
        hasFocus = false
        waitingForFocus = false
        if (request != null) audioManager.abandonAudioFocusRequest(request)
    }

    override fun onDestroy() {
        unregisterReceiver(becomingNoisyReceiver)
        abandonAudioFocus()
        narratorNotification.close()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val ACTION_SHOW = "my.dreamora.narration.SHOW"

        fun start(context: Context) {
            val intent = Intent(context, NarratorMediaControlsService::class.java).setAction(ACTION_SHOW)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (error: IllegalStateException) {
                Timber.w(error, "Android blocked starting narration controls in the background")
            } catch (error: SecurityException) {
                Timber.w(error, "Android rejected the narration foreground service")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, NarratorMediaControlsService::class.java))
        }
    }
}
