package my.dreamora.features.reader.services

import android.media.session.PlaybackState
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import my.dreamora.reader.R

internal enum class NarratorAction(@DrawableRes val iconRes: Int, @StringRes val labelRes: Int) {
    Previous(R.drawable.ic_media_control_previous, R.string.narration_previous_passage),
    Play(R.drawable.ic_media_control_play, R.string.media_control_play),
    Pause(R.drawable.ic_media_control_pause, R.string.media_control_pause),
    Next(R.drawable.ic_media_control_next, R.string.narration_next_passage),
    Stop(R.drawable.ic_media_control_stop, R.string.narration_stop);

    val intentAction: String get() = "my.dreamora.narration.$name"
}

/** Both older notification buttons and Android 13+'s system media controls use this state. */
internal data class NarratorTransport(val playing: Boolean, val loading: Boolean, val hasPassage: Boolean) {
    val sessionState: Int get() = when {
        !playing -> PlaybackState.STATE_PAUSED
        loading -> PlaybackState.STATE_BUFFERING
        else -> PlaybackState.STATE_PLAYING
    }
    val speed: Float get() = if (sessionState == PlaybackState.STATE_PLAYING) 1f else 0f

    val sessionActions: Long get() {
        val transport = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP
        return if (hasPassage) transport or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SKIP_TO_NEXT
        else transport
    }

    val notificationActions: List<NarratorAction> get() = buildList {
        if (hasPassage) add(NarratorAction.Previous)
        add(if (playing) NarratorAction.Pause else NarratorAction.Play)
        if (hasPassage) add(NarratorAction.Next)
        add(NarratorAction.Stop)
    }

    val compactActionIndices: IntArray get() = if (hasPassage) intArrayOf(0, 1, 2) else intArrayOf(0)
}
