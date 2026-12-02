package com.example.zombie_map.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Types de zombies, objets et mode survie. */
class GameplayTest {

    private val start = LatLon(48.8566, 2.3522)
    private val silent = 3.0
    private val loud = 9.0

    private fun at(north: Double, east: Double = 0.0) = GeoMath.offset(start, north, east)

    private fun zombie(north: Double, type: ZombieType = ZombieType.WALKER, chasing: Boolean = false) =
        at(north).let { p -> Zombie(p, p, 1.0, type).apply { if (chasing) state = ZombieState.CHASING } }

    private fun engine(zombies: List<Zombie>, mode: GameMode = GameMode.CLASSIC, objectives: List<Objective> = listOf(Objective(at(0.0, 5_000.0)))) =
        GameEngine(
            GameSettings(Difficulty.NORMAL, mode = mode),
            zombies, objectives,
            extraction = if (mode == GameMode.SURVIVAL) null else at(0.0, -5_000.0),
            random = Random(1),
            spawner = Spawner(null, Random(2)),
        )

    // ------------------------------------------------------------ Types de zombies

    @Test
    fun `un coureur va bien plus vite qu'un zombie ordinaire`() {
        val walker = zombie(100.0, chasing = true)
        val runner = Zombie(at(0.0, 100.0), at(0.0, 100.0), 1.0, ZombieType.RUNNER).apply { state = ZombieState.CHASING }
        engine(listOf(walker, runner)).tick(start, silent, 1.0)
        assertEquals(100.0 - 10.0 / 3.6, GeoMath.distanceMeters(walker.position, start), 0.01)
        assertEquals(100.0 - 10.0 / 3.6 * 1.8, GeoMath.distanceMeters(runner.position, start), 0.01)
    }

    @Test
    fun `un traqueur ne lache jamais la piste`() {
        val stalker = zombie(350.0, ZombieType.STALKER, chasing = true)
        val walker = Zombie(at(0.0, 350.0), at(0.0, 350.0), 1.0).apply { state = ZombieState.CHASING }
        engine(listOf(stalker, walker)).tick(start, silent, 0.1)
        assertEquals(ZombieState.CHASING, stalker.state)
        assertEquals(ZombieState.WANDERING, walker.state)
    }

    @Test
    fun `un hurleur alerte toute la horde autour de lui, une seule fois`() {
        val screamer = zombie(15.0, ZombieType.SCREAMER) // te voit
        val near = zombie(315.0)                        // à 300 m du hurleur
        val far = zombie(430.0)                         // à 415 m : hors de portée du cri (et de la meute)
        val game = engine(listOf(screamer, near, far))

        val events = game.tick(start, silent, 0.1)
        assertEquals(1, events.count { it is GameEvent.Scream })
        assertEquals(ZombieState.CHASING, near.state)
        assertEquals(ZombieState.WANDERING, far.state)

        // Alerté, il ne lâche pas la piste même à plus de 300 m du joueur…
        game.tick(start, silent, 1.0)
        assertEquals(ZombieState.CHASING, near.state)
        // … et le hurleur ne hurle plus
        assertTrue(game.tick(start, silent, 0.1).none { it is GameEvent.Scream })
    }

    // ------------------------------------------------------------ Objets

    @Test
    fun `le leurre detourne la horde pendant 30 secondes`() {
        val z = zombie(50.0, chasing = true)
        val game = engine(listOf(z))
        game.receiveItem(Item.LURE)
        assertTrue(game.useItem(Item.LURE, start)) // posé au point de départ
        assertEquals(0, game.itemCount(Item.LURE))

        // Le joueur s'éloigne en silence vers le sud : le zombie va au leurre, pas vers lui
        val player = at(-300.0)
        repeat(29) { game.tick(player, silent, 1.0) }
        assertEquals(ZombieState.LURED, z.state)
        assertTrue(GeoMath.distanceMeters(z.position, start) <= Tuning.LURE_REACHED_M + 0.01)

        val events = game.tick(player, silent, 1.0)
        assertTrue(events.contains(GameEvent.LureExpired))
        assertNull(game.lure)
        assertEquals(ZombieState.WANDERING, z.state)
    }

    @Test
    fun `un seul leurre a la fois, et rien sans inventaire`() {
        val game = engine(emptyList())
        assertFalse(game.useItem(Item.LURE, start))
        game.receiveItem(Item.LURE)
        game.receiveItem(Item.LURE)
        assertTrue(game.useItem(Item.LURE, start))
        assertFalse(game.useItem(Item.LURE, start))
        assertEquals(1, game.itemCount(Item.LURE))
    }

    @Test
    fun `sous adrenaline on reste silencieux en courant`() {
        val z = zombie(150.0)
        val game = engine(listOf(z))
        game.receiveItem(Item.ADRENALINE)
        assertTrue(game.useItem(Item.ADRENALINE, start))

        repeat(29) { game.tick(start, loud, 1.0) }
        assertEquals(ZombieState.WANDERING, z.state)

        val events = game.tick(start, loud, 1.0)
        assertTrue(events.contains(GameEvent.AdrenalineExpired))
        z.position = at(150.0)
        game.tick(start, loud, 0.1)
        assertEquals(ZombieState.CHASING, z.state)
    }

    @Test
    fun `une vie bonus rend un coeur, sinon elle devient un autre objet`() {
        val z = zombie(1.0, chasing = true)
        val game = engine(listOf(z))
        game.tick(start, silent, 0.1) // morsure
        assertEquals(2, game.lives)

        assertEquals(Item.EXTRA_LIFE, game.receiveItem(Item.EXTRA_LIFE))
        assertEquals(3, game.lives)

        val other = game.receiveItem(Item.EXTRA_LIFE)
        assertTrue(other == Item.LURE || other == Item.ADRENALINE)
        assertEquals(3, game.lives)
        assertEquals(1, game.itemCount(other))
    }

    @Test
    fun `en survie un ravitaillement contient toujours un objet`() {
        val supply = Objective(at(5.0))
        val game = engine(emptyList(), GameMode.SURVIVAL, listOf(supply))
        val events = game.tick(start, silent, 0.1)
        assertTrue(events.contains(GameEvent.ObjectiveCollected(supply)))
        assertEquals(1, events.count { it is GameEvent.ItemFound })
    }

    // ------------------------------------------------------------ Mode survie

    @Test
    fun `en survie la horde grossit a chaque vague et des ravitaillements tombent`() {
        val game = engine(emptyList(), GameMode.SURVIVAL, emptyList())
        assertNull(game.extraction)

        val events = ArrayList<GameEvent>()
        repeat(60) { events += game.tick(start, silent, 1.0) }
        assertEquals(listOf(GameEvent.WaveIncoming(1, 6)), events.filterIsInstance<GameEvent.WaveIncoming>())
        assertEquals(6, game.zombies.size)
        game.zombies.forEach { assertTrue(GeoMath.distanceMeters(start, it.home) in 249.9..500.1) }

        repeat(30) { events += game.tick(start, silent, 1.0) }
        assertEquals(1, events.count { it is GameEvent.SupplyDropped })
        assertEquals(1, game.remainingObjectives.size)

        repeat(30) { events += game.tick(start, silent, 1.0) }
        assertEquals(6 + 9, game.zombies.size) // 2e vague : 6 + 3
        assertFalse(game.isOver)
        assertTrue(events.none { it is GameEvent.ExtractionUnlocked || it is GameEvent.Victory })
    }

    @Test
    fun `une partie survie demarre avec deux ravitaillements et sans extraction`() {
        val game = GameEngine.create(GameSettings(Difficulty.HARD, 1_000.0, mode = GameMode.SURVIVAL), start, Random(4))
        assertNull(game.extraction)
        assertEquals(Tuning.SURVIVAL_START_SUPPLIES, game.remainingObjectives.size)
        game.remainingObjectives.forEach {
            assertTrue(GeoMath.distanceMeters(start, it.position) in Tuning.SURVIVAL_SUPPLY_MIN_M - 0.1..Tuning.SURVIVAL_SUPPLY_MAX_M + 0.1)
        }
    }

    @Test
    fun `les types de zombies respectent leurs proportions`() {
        val spawner = Spawner(null, Random(9))
        val counts = List(10_000) { spawner.randomType() }.groupingBy { it }.eachCount()
        for (type in ZombieType.entries) {
            assertEquals(type.spawnWeight / 100.0, (counts[type] ?: 0) / 10_000.0, 0.02)
        }
    }
}
