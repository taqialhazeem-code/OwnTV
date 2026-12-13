package tv.own.owntv.features.externalplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.own.owntv.core.model.MediaType

class ExternalPlayerResultTest {

    @Test
    fun mxPlayerCompletion_omitsPositionAndDuration_returnsCompleted() {
        val outcome = ExternalPlayerResultParser.parseValues(
            resultOk = true,
            endBy = "playback_completion",
            positionMs = null,
            durationMs = null,
            fallbackDurationMs = 5_400_000L,
        )
        assertEquals(ExternalPlayerOutcome.Completed, outcome)
    }

    @Test
    fun mxPlayerUserExit_returnsPositionAndDuration() {
        val outcome = ExternalPlayerResultParser.parseValues(
            resultOk = true,
            endBy = "user",
            positionMs = 1_234_000L,
            durationMs = 3_600_000L,
            fallbackDurationMs = 0L,
        )
        assertEquals(ExternalPlayerOutcome.Progress(1_234_000L, 3_600_000L), outcome)
    }

    @Test
    fun missingDurationFromPlayer_usesFallbackDuration() {
        val outcome = ExternalPlayerResultParser.parseValues(
            resultOk = true,
            endBy = "user",
            positionMs = 900_000L,
            durationMs = null,
            fallbackDurationMs = 2_700_000L,
        )
        assertEquals(ExternalPlayerOutcome.Progress(900_000L, 2_700_000L), outcome)
    }

    @Test
    fun missingDurationEverywhere_keepsPositionWithZeroDuration() {
        val outcome = ExternalPlayerResultParser.parseValues(
            resultOk = true,
            endBy = "user",
            positionMs = 45_000L,
            durationMs = null,
            fallbackDurationMs = 0L,
        )
        assertEquals(ExternalPlayerOutcome.Progress(45_000L, 0L), outcome)
    }

    @Test
    fun cancelledWithoutExtras_returnsCancelledOrUnknown() {
        val outcome = ExternalPlayerResultParser.parseValues(
            resultOk = false,
            endBy = null,
            positionMs = null,
            durationMs = null,
        )
        assertEquals(ExternalPlayerOutcome.CancelledOrUnknown, outcome)
    }

    @Test
    fun zeroPosition_returnsCancelledOrUnknown() {
        val outcome = ExternalPlayerResultParser.parseValues(
            resultOk = true,
            endBy = "user",
            positionMs = 0L,
            durationMs = 1_000_000L,
        )
        assertEquals(ExternalPlayerOutcome.CancelledOrUnknown, outcome)
    }

    @Test
    fun isCompletedProgress_matchesNinetyFivePercentThreshold() {
        assertFalse(ExternalPlayerResultParser.isCompletedProgress(940L, 1_000L))
        assertTrue(ExternalPlayerResultParser.isCompletedProgress(950L, 1_000L))
        assertTrue(ExternalPlayerResultParser.isCompletedProgress(1L, 1L))
        assertFalse(ExternalPlayerResultParser.isCompletedProgress(500L, 0L))
    }

    @Test
    fun pendingPlayback_roundTripsMovieAndEpisode() {
        val movie = PendingExternalPlayback(
            profileId = 2L,
            mediaType = MediaType.MOVIE,
            itemId = 42L,
            seriesId = null,
            fallbackDurationMs = 7_200_000L,
            autoAdvanceOnComplete = false,
        )
        assertEquals(movie, PendingExternalPlayback.deserialize(movie.serialize()))

        val episode = PendingExternalPlayback(
            profileId = 1L,
            mediaType = MediaType.EPISODE,
            itemId = 105L,
            seriesId = 12L,
            fallbackDurationMs = 2_400_000L,
            autoAdvanceOnComplete = true,
            startPositionMs = 120_000L,
            launchedAtUptimeMs = 50_000L,
            launchedAtEpochMs = 1_700_000_000_000L,
        )
        assertEquals(episode, PendingExternalPlayback.deserialize(episode.serialize()))
        assertNull(PendingExternalPlayback.deserialize("invalid"))
        assertNull(PendingExternalPlayback.deserialize(null))
    }

    @Test
    fun estimateOnAbandon_ignoresShortExitsAndCapsAtNinetyPercent() {
        assertNull(
            ExternalPlayerResultParser.estimateOnAbandon(
                startPositionMs = 0L,
                launchedAtUptimeMs = 10_000L,
                nowUptimeMs = 25_000L,
                launchedAtEpochMs = 100_000L,
                nowEpochMs = 115_000L,
                fallbackDurationMs = 1_000_000L,
            ),
        )

        val mid = ExternalPlayerResultParser.estimateOnAbandon(
            startPositionMs = 60_000L,
            launchedAtUptimeMs = 10_000L,
            nowUptimeMs = 190_000L,
            launchedAtEpochMs = 100_000L,
            nowEpochMs = 280_000L,
            fallbackDurationMs = 1_000_000L,
        )
        assertEquals(ExternalPlayerOutcome.Progress(240_000L, 1_000_000L), mid)

        val capped = ExternalPlayerResultParser.estimateOnAbandon(
            startPositionMs = 800_000L,
            launchedAtUptimeMs = 10_000L,
            nowUptimeMs = 510_000L,
            launchedAtEpochMs = 100_000L,
            nowEpochMs = 600_000L,
            fallbackDurationMs = 1_000_000L,
        )
        assertEquals(ExternalPlayerOutcome.Progress(900_000L, 1_000_000L), capped)
    }
}
