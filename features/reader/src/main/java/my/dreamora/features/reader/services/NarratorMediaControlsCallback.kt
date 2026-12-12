package my.dreamora.features.reader.services

import android.content.Intent
import android.media.session.MediaSession
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import my.dreamora.features.reader.features.ReaderTextToSpeech

/** The system card, notification buttons, and headset all control the same reader. */
internal class NarratorMediaControlsCallback(
    private val reader: ReaderTextToSpeech,
    private val isCurrent: () -> Boolean,
    private val onUserPaused: () -> Unit,
    private val onStopped: () -> Unit,
) : MediaSession.Callback() {
    private val lastSkipTimes = mutableMapOf<NarratorAction, Long>()

    fun dispatch(action: NarratorAction) {
        if (!isCurrent()) return
        when (action) {
            NarratorAction.Play -> if (!reader.state.isPlaying.value) reader.state.setPlaying(true)
            NarratorAction.Pause -> {
                reader.state.setPlaying(false)
                onUserPaused()
            }
            NarratorAction.Previous, NarratorAction.Next -> {
                if (!reader.state.isThereActiveItem.value) return
                val now = SystemClock.elapsedRealtime()
                if (lastSkipTimes[action]?.let { now - it < 450 } == true) return
                lastSkipTimes[action] = now
                if (action == NarratorAction.Previous) reader.state.playPreviousItem()
                else reader.state.playNextItem()
            }
            NarratorAction.Stop -> onStopped()
        }
    }

    override fun onPlay() = dispatch(NarratorAction.Play)
    override fun onPause() = dispatch(NarratorAction.Pause)
    override fun onStop() = dispatch(NarratorAction.Stop)
    override fun onSkipToPrevious() = dispatch(NarratorAction.Previous)
    override fun onSkipToNext() = dispatch(NarratorAction.Next)
    override fun onRewind() = onSkipToPrevious()
    override fun onFastForward() = onSkipToNext()

    override fun onCustomAction(action: String, extras: Bundle?) {
        if (action == NarratorAction.Stop.intentAction) onStop()
    }

    override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
        if (!isCurrent()) return false
        val event = IntentCompat.getParcelableExtra(mediaButtonIntent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            ?: return super.onMediaButtonEvent(mediaButtonIntent)
        val action = when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY -> NarratorAction.Play
            KeyEvent.KEYCODE_MEDIA_PAUSE -> NarratorAction.Pause
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK ->
                if (reader.state.isPlaying.value) NarratorAction.Pause else NarratorAction.Play
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> NarratorAction.Previous
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> NarratorAction.Next
            KeyEvent.KEYCODE_MEDIA_STOP -> NarratorAction.Stop
            else -> return super.onMediaButtonEvent(mediaButtonIntent)
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) dispatch(action)
        return true
    }
}
