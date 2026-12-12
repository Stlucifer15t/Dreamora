package my.dreamora.features.reader.services

import android.media.session.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NarratorTransportTest {
    @Test
    fun playingShowsPauseBetweenTheTwoPassageControls() {
        val transport = NarratorTransport(playing = true, loading = false, hasPassage = true)

        assertEquals(PlaybackState.STATE_PLAYING, transport.sessionState)
        assertEquals(1f, transport.speed, 0f)
        assertEquals(
            listOf(NarratorAction.Previous, NarratorAction.Pause, NarratorAction.Next),
            transport.compactActionIndices.map(transport.notificationActions::get),
        )
        assertEquals(NarratorAction.Stop, transport.notificationActions.last())
        assertTrue(transport.hasAction(PlaybackState.ACTION_PLAY_PAUSE))
        assertTrue(transport.hasAction(PlaybackState.ACTION_SKIP_TO_PREVIOUS))
        assertTrue(transport.hasAction(PlaybackState.ACTION_SKIP_TO_NEXT))
        assertFalse(transport.hasAction(PlaybackState.ACTION_SEEK_TO))
    }

    @Test
    fun pausedShowsPlayEvenWhenTheLastPassageWasLoading() {
        val transport = NarratorTransport(playing = false, loading = true, hasPassage = true)

        assertEquals(PlaybackState.STATE_PAUSED, transport.sessionState)
        assertEquals(0f, transport.speed, 0f)
        assertTrue(NarratorAction.Play in transport.notificationActions)
        assertFalse(NarratorAction.Pause in transport.notificationActions)
    }

    @Test
    fun startingBeforeTheFirstPassageHasBufferingAndStopWithoutFakeSkipActions() {
        val transport = NarratorTransport(playing = true, loading = true, hasPassage = false)

        assertEquals(PlaybackState.STATE_BUFFERING, transport.sessionState)
        assertEquals(0f, transport.speed, 0f)
        assertEquals(listOf(NarratorAction.Pause, NarratorAction.Stop), transport.notificationActions)
        assertEquals(listOf(0), transport.compactActionIndices.toList())
        assertTrue(transport.hasAction(PlaybackState.ACTION_STOP))
        assertFalse(transport.hasAction(PlaybackState.ACTION_SKIP_TO_PREVIOUS))
        assertFalse(transport.hasAction(PlaybackState.ACTION_SKIP_TO_NEXT))
    }

    private fun NarratorTransport.hasAction(action: Long): Boolean = sessionActions and action != 0L
}
