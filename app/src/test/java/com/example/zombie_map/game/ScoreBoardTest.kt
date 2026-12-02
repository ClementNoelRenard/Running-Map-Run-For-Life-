package com.example.zombie_map.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoreBoardTest {

    private var clock = 1_700_000_000_000L

    private fun run(
        victory: Boolean = true,
        durationMs: Long = 600_000,
        distance: Double = 2_000.0,
        bags: Int = 5,
        total: Int = 5,
        difficulty: Difficulty = Difficulty.NORMAL,
        radius: Int = 1_000,
    ) = GameRecord(clock++, victory, durationMs, distance, bags, total, difficulty, radius)

    @Test
    fun `premiere victoire = record, plus lente = pas record, plus rapide = record`() {
        val board = ScoreBoard()
        assertTrue(board.add(run(durationMs = 600_000)))
        assertFalse(board.add(run(durationMs = 700_000)))
        assertTrue(board.add(run(durationMs = 500_000)))
        assertEquals(500_000, board.best(Difficulty.NORMAL, 1_000, 5)!!.durationMs)
    }

    @Test
    fun `une defaite n'est jamais un record`() {
        val board = ScoreBoard()
        assertFalse(board.add(run(victory = false, durationMs = 10)))
        assertNull(board.best(Difficulty.NORMAL, 1_000, 5))
    }

    @Test
    fun `les records ne se comparent qu'a reglages identiques`() {
        val board = ScoreBoard()
        board.add(run(durationMs = 300_000, difficulty = Difficulty.EASY))
        assertTrue(board.add(run(durationMs = 900_000, difficulty = Difficulty.HARD)))
        assertTrue(board.add(run(durationMs = 900_000, radius = 2_000)))
        assertTrue(board.add(run(durationMs = 900_000, total = 10, bags = 10)))
        assertNull(board.best(Difficulty.NORMAL, 500, 5))
    }

    @Test
    fun `les records sont classes du plus difficile au plus facile`() {
        val board = ScoreBoard()
        board.add(run(difficulty = Difficulty.EASY))
        board.add(run(difficulty = Difficulty.HARD))
        board.add(run(difficulty = Difficulty.NORMAL))
        board.add(run(difficulty = Difficulty.HARD, durationMs = 1))
        assertEquals(
            listOf(Difficulty.HARD, Difficulty.NORMAL, Difficulty.EASY),
            board.bests().map { it.difficulty },
        )
        assertEquals(1L, board.bests().first().durationMs)
    }

    @Test
    fun `dernieres parties et statistiques`() {
        val board = ScoreBoard()
        board.add(run(distance = 1_000.0))
        board.add(run(victory = false, distance = 500.0))
        val last = run(distance = 250.0).also { board.add(it) }
        assertEquals(last, board.recent(1).single())
        assertEquals(3, board.gamesPlayed)
        assertEquals(2, board.victories)
        assertEquals(1_750.0, board.totalDistanceMeters, 0.001)
    }

    @Test
    fun `sauvegarde puis relecture a l'identique`() {
        val board = ScoreBoard()
        board.add(run())
        board.add(run(victory = false, distance = 123.4, bags = 2, difficulty = Difficulty.HARD, radius = 5_000))
        val reloaded = ScoreBoard.decode(board.encode())
        assertEquals(board.records, reloaded.records)
    }

    @Test
    fun `les lignes abimees sont ignorees`() {
        val good = ScoreBoard().apply { add(run()) }.encode()
        val reloaded = ScoreBoard.decode("n'importe quoi\n$good\n1;2;3\n;;;;;;;\n")
        assertEquals(1, reloaded.gamesPlayed)
        assertEquals(0, ScoreBoard.decode(null).gamesPlayed)
        assertEquals(0, ScoreBoard.decode("").gamesPlayed)
    }

    @Test
    fun `l'historique est limite mais garde toujours les records`() {
        val board = ScoreBoard()
        val record = run(durationMs = 1_000)
        board.add(record)
        repeat(ScoreBoard.MAX_RECORDS + 50) { board.add(run(victory = false, distance = 100.0)) }
        assertEquals(ScoreBoard.MAX_RECORDS, board.records.size)
        assertEquals(record, board.best(Difficulty.NORMAL, 1_000, 5))
        // Les cumuls ne baissent jamais, même quand de vieilles parties sortent de l'historique
        assertEquals(ScoreBoard.MAX_RECORDS + 51, board.gamesPlayed)
        assertEquals(2_000.0 + (ScoreBoard.MAX_RECORDS + 50) * 100.0, board.totalDistanceMeters, 0.01)
        assertEquals(ScoreBoard.MAX_RECORDS + 51, ScoreBoard.decode(board.encode()).gamesPlayed)
    }
}
