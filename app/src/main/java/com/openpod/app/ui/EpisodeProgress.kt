package com.openpod.app.ui

import com.openpod.app.data.db.EpisodeEntity
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Partial-progress indicator for the podcast episode list (OpenPod 1.65).
 *
 * Started rows get a ring around Play plus "52% · 36 min left". Finished rows get a check in a
 * full ring. Untouched rows keep a plain Play button.
 */
object EpisodeProgress {
    enum class State { UNTOUCHED, STARTED, FINISHED }

    data class Progress(
        val state: State,
        /** 0..1 ring fill. Null when the duration is unknown. */
        val fraction: Float?,
        /** Whole percent shown in the label, 1..99 for started rows with a known duration. */
        val percent: Int?,
        val remainingMs: Long?
    )

    fun compute(durationMs: Long, positionMs: Long, completed: Boolean): Progress {
        if (completed) return Progress(State.FINISHED, 1f, 100, 0L)
        val position = positionMs.coerceAtLeast(0L)
        if (position <= 0L) return Progress(State.UNTOUCHED, 0f, 0, durationMs.takeIf { it > 0L })
        if (durationMs <= 0L) return Progress(State.STARTED, null, null, null)
        val clamped = position.coerceAtMost(durationMs)
        val fraction = clamped.toFloat() / durationMs.toFloat()
        val percent = (fraction * 100f).roundToInt().coerceIn(1, 99)
        return Progress(State.STARTED, fraction.coerceIn(0f, 1f), percent, durationMs - clamped)
    }

    /** "36 min left", "1 hr 5 min left", or "<1 min left". */
    fun timeLeftLabel(remainingMs: Long): String {
        val minutes = ceil(remainingMs.coerceAtLeast(0L) / 60_000.0).toLong()
        return when {
            remainingMs <= 0L -> "<1 min left"
            minutes < 60L -> "$minutes min left"
            minutes % 60L == 0L -> "${minutes / 60L} hr left"
            else -> "${minutes / 60L} hr ${minutes % 60L} min left"
        }
    }

    /** Text under the title for started rows, e.g. "52% · 36 min left". Null for other states. */
    fun startedLabel(progress: Progress): String? {
        if (progress.state != State.STARTED) return null
        val percent = progress.percent
        val remaining = progress.remainingMs
        return if (percent == null || remaining == null) "In progress" else "$percent% · ${timeLeftLabel(remaining)}"
    }

    const val PLAYED_LABEL = "✓ Played"

    /**
     * The most recently played episode among [episodes] (one podcast's list):
     * the episode loaded in the player when it belongs here, else the newest [EpisodeEntity.lastPlayedAt],
     * else the app-wide last episode (installs from before 1.65 have no per-episode time yet).
     */
    fun lastPlayedId(episodes: List<EpisodeEntity>, playerEpisodeId: Long?, appLastEpisodeId: Long): Long? {
        if (episodes.isEmpty()) return null
        if (playerEpisodeId != null && playerEpisodeId > 0L && episodes.any { it.id == playerEpisodeId }) {
            return playerEpisodeId
        }
        val stamped = episodes.filter { it.lastPlayedAt > 0L }.maxByOrNull { it.lastPlayedAt }
        if (stamped != null) return stamped.id
        if (appLastEpisodeId > 0L && episodes.any { it.id == appLastEpisodeId }) return appLastEpisodeId
        return null
    }
}
