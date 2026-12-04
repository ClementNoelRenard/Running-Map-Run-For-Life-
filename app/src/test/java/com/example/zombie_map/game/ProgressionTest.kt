package com.example.zombie_map.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Modes survie et défi du jour dans les scores, badges, rangs, export GPX. */
class ProgressionTest {

    private val utc = ZoneOffset.UTC

    private fun at(date: LocalDate, hour: Int = 12) = date.atTime(hour, 0).toInstant(utc).toEpochMilli()

    private fun record(
        date: LocalDate = LocalDate.of(2026, 12, 1),
        mode: GameMode = GameMode.CLASSIC,
        victory: Boolean = true,
        durationMs: Long = 600_000,
        distance: Double = 2_000.0,
        bags: Int = 5,
        difficulty: Difficulty = Difficulty.NORMAL,
        hits: Int = 1,
        hour: Int = 12,
    ) = GameRecord(at(date, hour), victory, durationMs, distance, bags, 5, difficulty, 1_000, mode, hits)

    // ------------------------------------------------------------ Scores par mode

    @Test
    fun `en survie le record est la plus longue duree, par difficulte`() {
        val board = ScoreBoard()
        assertTrue(board.add(record(mode = GameMode.SURVIVAL, victory = false, durationMs = 300_000), utc))
        assertFalse(board.add(record(mode = GameMode.SURVIVAL, victory = false, durationMs = 200_000), utc))
        assertTrue(board.add(record(mode = GameMode.SURVIVAL, victory = false, durationMs = 400_000), utc))
        assertTrue(board.add(record(mode = GameMode.SURVIVAL, victory = false, durationMs = 10_000, difficulty = Difficulty.HARD), utc))
        assertEquals(400_000L, board.survivalBest(Difficulty.NORMAL)!!.durationMs)
        assertEquals(listOf(Difficulty.HARD, Difficulty.NORMAL), board.survivalBests().map { it.difficulty })
        assertNull(board.best(Difficulty.NORMAL, 1_000, 5)) // ne compte pas comme record classique
    }

    @Test
    fun `defi du jour - record par date et serie de jours`() {
        val board = ScoreBoard()
        val d1 = LocalDate.of(2026, 12, 1)
        assertTrue(board.add(record(d1, GameMode.DAILY, durationMs = 500_000), utc))
        assertFalse(board.add(record(d1, GameMode.DAILY, durationMs = 600_000, hour = 14), utc))
        assertTrue(board.add(record(d1.plusDays(1), GameMode.DAILY, durationMs = 900_000), utc)) // nouveau jour
        board.add(record(d1.plusDays(2), GameMode.DAILY, victory = false), utc) // raté : ne compte pas

        assertEquals(500_000L, board.dailyBest(d1, utc)!!.durationMs)
        assertEquals(2, board.dailyStreak(d1.plusDays(1), utc))
        assertEquals(2, board.dailyStreak(d1.plusDays(2), utc)) // celui du jour reste à faire
        assertEquals(0, board.dailyStreak(d1.plusDays(4), utc))
        assertEquals(2, board.longestDailyStreak(utc))
    }

    @Test
    fun `l'ancien format de sauvegarde est toujours lu`() {
        val old = "1700000000000;1;600000;2000.0;5;5;NORMAL;1000"
        val board = ScoreBoard.decode(old)
        assertEquals(GameMode.CLASSIC, board.records.single().mode)
        assertEquals(0, board.records.single().hits)
    }

    @Test
    fun `mode et morsures sont sauvegardes`() {
        val board = ScoreBoard()
        board.add(record(mode = GameMode.SURVIVAL, hits = 3), utc)
        assertEquals(board.records, ScoreBoard.decode(board.encode()).records)
    }

    // ------------------------------------------------------------ Défi du jour

    @Test
    fun `le defi du jour est le meme pour tout le monde et change chaque jour`() {
        val day = LocalDate.of(2026, 12, 2)
        val a = DailyChallenge.forDate(day)
        assertEquals(a, DailyChallenge.forDate(day))
        assertEquals(GameMode.DAILY, a.settings.mode)
        assertTrue(a.settings.objectiveCount in 3..7)
        assertTrue(a.settings.gameRadiusMeters in 500.0..1_500.0)
        val week = (0L until 7L).map { DailyChallenge.forDate(day.plusDays(it)).seed }.toSet()
        assertEquals(7, week.size)
        assertNotEquals(a.seed, DailyChallenge.forDate(day.plusDays(1)).seed)
    }

    // ------------------------------------------------------------ Badges

    @Test
    fun `aucun badge sans partie`() {
        assertTrue(Achievements.unlocked(ScoreBoard(), utc).isEmpty())
    }

    @Test
    fun `les badges se debloquent selon les exploits`() {
        val board = ScoreBoard()
        val d = LocalDate.of(2026, 12, 1)
        board.add(record(victory = false, distance = 1_000.0, hits = 3), utc)
        assertEquals(setOf(Badge.FIRST_RUN), Achievements.unlocked(board, utc))

        board.add(record(distance = 10_500.0, difficulty = Difficulty.HARD, hits = 0, bags = 5), utc)
        assertEquals(
            setOf(Badge.FIRST_RUN, Badge.FIRST_WIN, Badge.ESCAPE_5K, Badge.TEN_K, Badge.HARD_WIN, Badge.FLAWLESS),
            Achievements.unlocked(board, utc),
        )

        board.add(record(mode = GameMode.SURVIVAL, victory = false, durationMs = 11 * 60_000L, distance = 32_000.0, bags = 40), utc)
        for (i in 0L until 3L) board.add(record(d.plusDays(i), GameMode.DAILY), utc)
        // « Sueurs froides » et « Plus vif que le lièvre » sont testés dans FeaturesTest
        assertEquals(Badge.entries.toSet() - Badge.CLOSE_CALL - Badge.PACER_BEATEN, Achievements.unlocked(board, utc))
    }

    // ------------------------------------------------------------ Rangs

    @Test
    fun `le rang suit les kilometres cumules`() {
        val start = Progression.status(0.0)
        assertEquals(Rank.PREY, start.rank)
        assertEquals(Rank.RUNNER, start.next)
        assertEquals(0.0, start.progress, 1e-9)

        val mid = Progression.status(12.5)
        assertEquals(Rank.RUNNER, mid.rank)
        assertEquals(Rank.SURVIVOR, mid.next)
        assertEquals(0.5, mid.progress, 1e-9)
        assertEquals(7.5, mid.kmToNext, 1e-9)

        val top = Progression.status(300.0)
        assertEquals(Rank.IMMORTAL, top.rank)
        assertNull(top.next)
        assertEquals(1.0, top.progress, 1e-9)
    }

    // ------------------------------------------------------------ GPX

    @Test
    fun `export GPX lisible par Strava et Garmin`() {
        val points = listOf(LatLon(48.8566, 2.3522), LatLon(48.857, 2.353))
        val times = listOf(at(LocalDate.of(2026, 12, 2), 18), at(LocalDate.of(2026, 12, 2), 18) + 5_000)
        val gpx = Gpx.write("Course <RunningMap> & zombies", points, times)
        assertTrue(gpx.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"))
        assertTrue(gpx.contains("""<gpx version="1.1" creator="RunningMap" xmlns="http://www.topografix.com/GPX/1/1">"""))
        assertTrue(gpx.contains("<name>Course &lt;RunningMap&gt; &amp; zombies</name>"))
        assertTrue(gpx.contains("""<trkpt lat="48.8566000" lon="2.3522000"><time>2026-12-02T18:00:00Z</time></trkpt>"""))
        assertTrue(gpx.contains("<time>2026-12-02T18:00:05Z</time>"))
        assertEquals(2, Regex("<trkpt ").findAll(gpx).count())
        assertTrue(gpx.trimEnd().endsWith("</gpx>"))
    }
}
