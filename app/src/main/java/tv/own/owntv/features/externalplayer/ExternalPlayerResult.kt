package tv.own.owntv.features.externalplayer

import android.app.Activity
import android.content.Intent
import tv.own.owntv.core.model.MediaType

/**
 * Outcome reported by an external player (MX Player `return_result=true`, VLC, mpv-android)
 * when playback ends or the user exits back to OwnTV.
 */
sealed interface ExternalPlayerOutcome {
    /** Playback finished naturally (`end_by == "playback_completion"`). */
    data object Completed : ExternalPlayerOutcome

    /** User exited mid-playback with a valid timestamp (`positionMs > 0`). */
    data class Progress(val positionMs: Long, val durationMs: Long) : ExternalPlayerOutcome

    /** Cancelled before playback started, or the player returned no position/completion data. */
    data object CancelledOrUnknown : ExternalPlayerOutcome
}

/**
 * Metadata for the currently launched external playback session so the returning
 * `ActivityResult` (or foreground resume fallback if Home/Recents closed the player)
 * knows which profile and item to persist progress/history for.
 */
data class PendingExternalPlayback(
    val profileId: Long,
    val mediaType: MediaType,
    val itemId: Long,
    val seriesId: Long? = null,
    val fallbackDurationMs: Long = 0L,
    val autoAdvanceOnComplete: Boolean = false,
    val startPositionMs: Long = 0L,
    val launchedAtUptimeMs: Long = 0L,
    val launchedAtEpochMs: Long = 0L,
) {
    fun serialize(): String = listOf(
        profileId.toString(),
        mediaType.name,
        itemId.toString(),
        seriesId?.toString().orEmpty(),
        fallbackDurationMs.toString(),
        autoAdvanceOnComplete.toString(),
        startPositionMs.toString(),
        launchedAtUptimeMs.toString(),
        launchedAtEpochMs.toString(),
    ).joinToString(FIELD_SEPARATOR)

    companion object {
        private const val FIELD_SEPARATOR = "|"

        fun deserialize(raw: String?): PendingExternalPlayback? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split(FIELD_SEPARATOR)
            if (parts.size < 6) return null
            val profileId = parts[0].toLongOrNull() ?: return null
            val mediaType = runCatching { MediaType.valueOf(parts[1]) }.getOrNull() ?: return null
            val itemId = parts[2].toLongOrNull() ?: return null
            val seriesId = parts[3].takeIf { it.isNotBlank() }?.toLongOrNull()
            val fallbackDurationMs = parts[4].toLongOrNull() ?: 0L
            val autoAdvance = parts[5].toBooleanStrictOrNull() ?: false
            val startPos = parts.getOrNull(6)?.toLongOrNull() ?: 0L
            val uptimeMs = parts.getOrNull(7)?.toLongOrNull() ?: 0L
            val epochMs = parts.getOrNull(8)?.toLongOrNull() ?: 0L
            return PendingExternalPlayback(
                profileId = profileId,
                mediaType = mediaType,
                itemId = itemId,
                seriesId = seriesId,
                fallbackDurationMs = fallbackDurationMs,
                autoAdvanceOnComplete = autoAdvance,
                startPositionMs = startPos,
                launchedAtUptimeMs = uptimeMs,
                launchedAtEpochMs = epochMs,
            )
        }
    }
}

object ExternalPlayerResultParser {
    private const val END_BY_COMPLETION = "playback_completion"
    private const val COMPLETED_FRACTION = 0.95f
    private const val MIN_FALLBACK_ELAPSED_MS = 30_000L
    private const val MAX_EPOCH_FALLBACK_MS = 10_800_000L
    private const val MAX_FALLBACK_FRACTION = 0.90f

    /** Pure Kotlin parser for external player result fields (unit-tested without Android mocks). */
    fun parseValues(
        resultOk: Boolean,
        endBy: String?,
        positionMs: Long?,
        durationMs: Long?,
        fallbackDurationMs: Long = 0L,
    ): ExternalPlayerOutcome {
        if (!resultOk && endBy == null && positionMs == null) {
            return ExternalPlayerOutcome.CancelledOrUnknown
        }
        if (endBy == END_BY_COMPLETION) {
            return ExternalPlayerOutcome.Completed
        }
        val pos = positionMs?.takeIf { it > 0L } ?: return ExternalPlayerOutcome.CancelledOrUnknown
        val dur = durationMs?.takeIf { it > 0L } ?: fallbackDurationMs.takeIf { it > 0L } ?: 0L
        return ExternalPlayerOutcome.Progress(positionMs = pos, durationMs = dur)
    }

    /**
     * Fallback estimate when the user leaves the external player via Home or closes it from
     * Recents so Android cannot deliver a player timestamp. Bounded below 90% of duration so a
     * wall-clock estimate never falsely marks a title as completed.
     */
    fun estimateOnAbandon(
        startPositionMs: Long,
        launchedAtUptimeMs: Long,
        nowUptimeMs: Long,
        launchedAtEpochMs: Long,
        nowEpochMs: Long,
        fallbackDurationMs: Long,
    ): ExternalPlayerOutcome.Progress? {
        val elapsedMs = when {
            launchedAtUptimeMs > 0L && nowUptimeMs >= launchedAtUptimeMs -> nowUptimeMs - launchedAtUptimeMs
            launchedAtEpochMs > 0L && nowEpochMs >= launchedAtEpochMs ->
                (nowEpochMs - launchedAtEpochMs).coerceAtMost(MAX_EPOCH_FALLBACK_MS)
            else -> 0L
        }
        if (elapsedMs < MIN_FALLBACK_ELAPSED_MS) return null
        val basePos = startPositionMs.coerceAtLeast(0L)
        val rawPos = basePos + elapsedMs
        val boundedPos = if (fallbackDurationMs > 0L) {
            val cap = (fallbackDurationMs * MAX_FALLBACK_FRACTION).toLong().coerceAtLeast(1L)
            rawPos.coerceAtMost(cap)
        } else {
            rawPos
        }
        if (boundedPos <= basePos) return null
        return ExternalPlayerOutcome.Progress(
            positionMs = boundedPos,
            durationMs = fallbackDurationMs.coerceAtLeast(0L),
        )
    }

    /** Parses an Android `ActivityResult` returned by MX Player, VLC, or mpv-android. */
    fun parseActivityResult(
        resultCode: Int,
        data: Intent?,
        fallbackDurationMs: Long = 0L,
    ): ExternalPlayerOutcome {
        if (data == null) return ExternalPlayerOutcome.CancelledOrUnknown
        val endBy = data.getStringExtra("end_by")
        val positionMs = data.readMsExtra("position") ?: data.readMsExtra("extra_position")
        val durationMs = data.readMsExtra("duration") ?: data.readMsExtra("extra_duration")
        return parseValues(
            resultOk = resultCode == Activity.RESULT_OK,
            endBy = endBy,
            positionMs = positionMs,
            durationMs = durationMs,
            fallbackDurationMs = fallbackDurationMs,
        )
    }

    fun isCompletedProgress(positionMs: Long, durationMs: Long): Boolean =
        durationMs > 0L && positionMs >= (durationMs * COMPLETED_FRACTION).toLong()

    private fun Intent.readMsExtra(key: String): Long? {
        val longVal = getLongExtra(key, -1L)
        if (longVal >= 0L) return longVal
        val intVal = getIntExtra(key, -1)
        if (intVal >= 0) return intVal.toLong()
        return null
    }
}
