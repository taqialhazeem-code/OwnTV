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
 * `ActivityResult` knows which profile and item to persist progress/history for.
 */
data class PendingExternalPlayback(
    val profileId: Long,
    val mediaType: MediaType,
    val itemId: Long,
    val seriesId: Long? = null,
    val fallbackDurationMs: Long = 0L,
    val autoAdvanceOnComplete: Boolean = false,
) {
    fun serialize(): String = listOf(
        profileId.toString(),
        mediaType.name,
        itemId.toString(),
        seriesId?.toString().orEmpty(),
        fallbackDurationMs.toString(),
        autoAdvanceOnComplete.toString(),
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
            return PendingExternalPlayback(
                profileId = profileId,
                mediaType = mediaType,
                itemId = itemId,
                seriesId = seriesId,
                fallbackDurationMs = fallbackDurationMs,
                autoAdvanceOnComplete = autoAdvance,
            )
        }
    }
}

object ExternalPlayerResultParser {
    private const val END_BY_COMPLETION = "playback_completion"
    private const val COMPLETED_FRACTION = 0.95f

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
