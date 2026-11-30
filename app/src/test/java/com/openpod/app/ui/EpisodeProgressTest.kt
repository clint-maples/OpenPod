package com.openpod.app.ui

import com.openpod.app.data.db.EpisodeEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Reference case: The Rest Is History. */
class EpisodeProgressTest {
    private val min = 60_000L

    @Test
    fun untouchedEpisodeIsZero() {
        val p = EpisodeProgress.compute(68 * min, 0L, completed = false)
        assertEquals(EpisodeProgress.State.UNTOUCHED, p.state)
        assertEquals(0f, p.fraction!!, 0f)
        assertNull(EpisodeProgress.startedLabel(p))
    }

    @Test
    fun titanicPartTwoAboutHalfway() {
        // 74 min episode, 38.5 min in.
        val p = EpisodeProgress.compute(74 * min, 38 * min + 30_000L, completed = false)
        assertEquals(EpisodeProgress.State.STARTED, p.state)
        assertEquals(52, p.percent)
        assertEquals(0.52f, p.fraction!!, 0.01f)
        assertEquals("52% · 36 min left", EpisodeProgress.startedLabel(p))
    }

    @Test
    fun rasputinBarelyStarted() {
        val p = EpisodeProgress.compute(63 * min, 7 * min + 30_000L, completed = false)
        assertEquals(12, p.percent)
        assertEquals("12% · 56 min left", EpisodeProgress.startedLabel(p))
    }

    @Test
    fun tinyProgressShowsOnePercentNotZero() {
        val p = EpisodeProgress.compute(70 * min, 1_000L, completed = false)
        assertEquals(1, p.percent)
    }

    @Test
    fun nearEndStaysBelowHundredUntilFinished() {
        val p = EpisodeProgress.compute(70 * min, 70 * min - 10_000L, completed = false)
        assertEquals(EpisodeProgress.State.STARTED, p.state)
        assertEquals(99, p.percent)
        assertEquals("99% · 1 min left", EpisodeProgress.startedLabel(p))
    }

    @Test
    fun positionPastDurationClamps() {
        val p = EpisodeProgress.compute(60 * min, 61 * min, completed = false)
        assertEquals(1f, p.fraction!!, 0f)
        assertEquals("99% · <1 min left", EpisodeProgress.startedLabel(p))
    }

    @Test
    fun finishedIsFullRing() {
        val p = EpisodeProgress.compute(70 * min, 0L, completed = true)
        assertEquals(EpisodeProgress.State.FINISHED, p.state)
        assertEquals(1f, p.fraction!!, 0f)
        assertNull(EpisodeProgress.startedLabel(p))
        assertEquals("✓ Played", EpisodeProgress.PLAYED_LABEL)
    }

    @Test
    fun unknownDurationIsInProgressWithEmptyRing() {
        val p = EpisodeProgress.compute(0L, 15 * min, completed = false)
        assertEquals(EpisodeProgress.State.STARTED, p.state)
        assertNull(p.fraction)
        assertNull(p.percent)
        assertEquals("In progress", EpisodeProgress.startedLabel(p))
    }

    @Test
    fun longEpisodesUseHours() {
        assertEquals("1 hr 5 min left", EpisodeProgress.timeLeftLabel(65 * min))
        assertEquals("2 hr left", EpisodeProgress.timeLeftLabel(120 * min))
        assertEquals("36 min left", EpisodeProgress.timeLeftLabel(35 * min + 30_000L))
    }

    @Test
    fun lastPlayedPrefersTheLoadedEpisodeInThisPodcast() {
        val list = listOf(ep(1, playedAt = 500L), ep(2, playedAt = 900L), ep(3))
        assertEquals(1L, EpisodeProgress.lastPlayedId(list, playerEpisodeId = 1L, appLastEpisodeId = 3L))
    }

    @Test
    fun lastPlayedUsesNewestTimestampWhenPlayerIsElsewhere() {
        val list = listOf(ep(1, playedAt = 500L), ep(2, playedAt = 900L), ep(3))
        assertEquals(2L, EpisodeProgress.lastPlayedId(list, playerEpisodeId = 99L, appLastEpisodeId = 3L))
    }

    @Test
    fun lastPlayedFallsBackToAppLastEpisodeForOldInstalls() {
        val list = listOf(ep(1), ep(2), ep(3))
        assertEquals(3L, EpisodeProgress.lastPlayedId(list, playerEpisodeId = 0L, appLastEpisodeId = 3L))
    }

    @Test
    fun noLastPlayedWhenNothingHerePlayed() {
        val list = listOf(ep(1), ep(2))
        assertNull(EpisodeProgress.lastPlayedId(list, playerEpisodeId = 99L, appLastEpisodeId = 42L))
        assertNull(EpisodeProgress.lastPlayedId(emptyList(), playerEpisodeId = 1L, appLastEpisodeId = 1L))
    }

    private fun ep(id: Long, playedAt: Long = 0L) = EpisodeEntity(
        id = id,
        podcastId = 1L,
        guid = "trih-$id",
        title = "Episode $id",
        audioUrl = "https://example.com/$id.mp3",
        lastPlayedAt = playedAt
    )
}
