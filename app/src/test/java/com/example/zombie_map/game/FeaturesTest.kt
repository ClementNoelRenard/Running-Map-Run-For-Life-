package com.example.zombie_map.game

import com.example.zombie_map.roads.OverpassClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.random.Random

/** Caches bonus, poussée, tir, glu, jour/nuit, mode lièvre, apparition atteignable, objectif hebdo. */
class FeaturesTest {

    private val start = LatLon(48.8566, 2.3522)
    private val silent = 3.0

    private fun at(north: Double, east: Double = 0.0) = GeoMath.offset(start, north, east)

    private fun zombie(north: Double, east: Double = 0.0, chasing: Boolean = false) =
        at(north, east).let { p -> Zombie(p, p, 1.0).apply { if (chasing) state = ZombieState.CHASING } }

    private fun engine(
        zombies: List<Zombie> = emptyList(),
        settings: GameSettings = GameSettings(Difficulty.NORMAL),
        bonuses: Boolean = false,
    ) = GameEngine(
        settings, zombies, listOf(Objective(at(0.0, 5_000.0))), extraction = at(0.0, -5_000.0),
        random = Random(1), spawner = Spawner(null, Random(2)), zoneCenter = start, spawnBonuses = bonuses,
    )

    /** Fait courir le joueur vers l'est par pas de [step] m ; retourne tous les événements. */
    private fun GameEngine.runEast(meters: Double, step: Double = 10.0, fromEast: Double = 0.0): List<GameEvent> {
        val events = ArrayList<GameEvent>()
        var east = fromEast
        while (east < fromEast + meters) {
            east += step
            events += tick(at(0.0, east), silent, 1.0)
        }
        return events
    }

    // ------------------------------------------------------------ Parcours

    @Test
    fun `le parcours donne le point a une distance et la direction de course`() {
        val track = Track()
        listOf(0.0, 10.0, 20.0, 30.0).forEach { track.add(at(it)) } // vers le nord
        assertEquals(30.0, track.distanceMeters, 0.01)
        assertEquals(15.0, GeoMath.distanceMeters(start, track.pointAt(15.0)!!), 0.01)
        assertEquals(start, track.pointAt(-5.0))
        assertEquals(at(30.0), track.pointAt(99.0))
        assertEquals(0.0, track.heading(20.0)!!, 1e-6) // plein nord
        assertNull(Track().heading(20.0))
    }

    // ------------------------------------------------------------ Apparition atteignable

    @Test
    fun `un point atteignable est sur une rue, a la bonne distance par les rues`() {
        val g = gridGraph(11, 100.0) // 1 km × 1 km
        val from = pos(500.0, 500.0)
        val spawner = Spawner(g, Random(5))
        val field = FlowField(g, 10_000.0).apply { compute(g.nearestNode(from)) }
        repeat(20) {
            val p = spawner.reachable(from, 150.0, 300.0, from, 1_000.0)
            val node = g.nearestNode(p)
            assertEquals(0.0, GeoMath.distanceMeters(p, g.position(node)), 1e-9)
            assertTrue(field.distanceToRoot(node) in 150.0..300.0)
        }
    }

    @Test
    fun `une cache apparait plutot devant le joueur`() {
        val g = gridGraph(11, 100.0)
        val from = pos(500.0, 500.0)
        val spawner = Spawner(g, Random(9))
        val east = PI / 2
        repeat(20) {
            val p = spawner.reachable(from, 60.0, 200.0, from, 1_000.0, heading = east, aheadRad = Math.toRadians(70.0))
            assertTrue(GeoMath.angleBetween(GeoMath.bearingRad(from, p), east) <= Math.toRadians(70.0) + 1e-9)
        }
    }

    @Test
    fun `sans plan, le point reste dans la zone`() {
        val spawner = Spawner(null, Random(3))
        repeat(50) {
            val p = spawner.reachable(at(400.0), 100.0, 300.0, start, 500.0)
            assertTrue(GeoMath.distanceMeters(at(400.0), p) in 100.0..300.0)
            assertTrue(GeoMath.distanceMeters(start, p) <= 500.0)
        }
    }

    // ------------------------------------------------------------ Caches bonus

    /** Court vers l'est jusqu'à l'apparition d'une cache ; retourne la cache et la position du joueur. */
    private fun GameEngine.runUntilBonus(): Pair<Bonus, LatLon> {
        var east = 0.0
        repeat(100) {
            east += 10.0
            val spotted = tick(at(0.0, east), silent, 1.0).filterIsInstance<GameEvent.BonusSpotted>().firstOrNull()
            if (spotted != null) return spotted.bonus to at(0.0, east)
        }
        throw AssertionError("aucune cache")
    }

    @Test
    fun `une cache apparait en courant, devant, se ramasse et contient un objet`() {
        val game = engine(bonuses = true)
        val (bonus, player) = game.runUntilBonus()
        assertTrue(bonus in game.bonuses)
        assertTrue(game.track.distanceMeters in Tuning.BONUS_EVERY_MIN_M..Tuning.BONUS_EVERY_MAX_M + 10)
        assertTrue(GeoMath.distanceMeters(player, bonus.position) in Tuning.BONUS_MIN_M..Tuning.BONUS_MAX_M)
        val east = PI / 2
        assertTrue(GeoMath.angleBetween(GeoMath.bearingRad(player, bonus.position), east) <= Math.toRadians(70.0) + 1e-9)

        val pickup = game.tick(bonus.position, silent, 0.1)
        assertTrue(pickup.contains(GameEvent.BonusCollected(bonus)))
        assertEquals(1, pickup.filterIsInstance<GameEvent.ItemFound>().size)
        assertFalse(bonus in game.bonuses)
    }

    @Test
    fun `une cache non ramassee finit par disparaitre`() {
        val game = engine(bonuses = true)
        val (bonus, player) = game.runUntilBonus()
        val events = game.tick(player, silent, Tuning.BONUS_LIFETIME_S)
        assertTrue(events.contains(GameEvent.BonusExpired(bonus)))
        assertFalse(bonus in game.bonuses)
    }

    // ------------------------------------------------------------ Énergie et poussée

    @Test
    fun `l'energie se charge en courant puis la poussee repousse et sonne les zombies`() {
        // Les zombies sont loin pendant la recharge, puis on les place autour du joueur
        val player = at(0.0, 330.0)
        val near = zombie(-600.0)
        val far = zombie(-900.0)
        val game = engine(listOf(near, far))
        assertFalse(game.canShove)
        val events = game.runEast(Tuning.SHOVE_CHARGE_M + 30)
        assertTrue(events.contains(GameEvent.ShoveReady))
        assertTrue(game.canShove)

        near.position = GeoMath.offset(player, 20.0, 0.0)
        far.position = GeoMath.offset(player, 200.0, 0.0)
        val withHorde = game
        assertEquals(1, withHorde.shove(player))
        assertEquals(20.0 + Tuning.SHOVE_DISTANCE_M, GeoMath.distanceMeters(near.position, player), 0.01)
        assertEquals(0.0, withHorde.energy, 1e-9)

        // Sonné : il ne bouge plus pendant quelques secondes
        val stunnedAt = near.position
        withHorde.tick(player, silent, 1.0)
        assertEquals(stunnedAt, near.position)
        assertEquals(0, withHorde.shove(player)) // énergie vide
    }

    // ------------------------------------------------------------ Tir

    @Test
    fun `on abat un zombie proche avec une cartouche`() {
        val close = zombie(25.0, chasing = true)
        val distant = zombie(60.0)
        val game = engine(listOf(close, distant))
        assertNull(game.shootTarget(start)) // pas de munitions

        assertEquals(Item.AMMO, game.receiveItem(Item.AMMO))
        assertEquals(Tuning.AMMO_PER_PICKUP, game.itemCount(Item.AMMO))
        assertEquals(close, game.shootTarget(start))
        assertNotNull(game.shoot(start))
        assertFalse(close in game.zombies)
        assertEquals(Tuning.AMMO_PER_PICKUP - 1, game.itemCount(Item.AMMO))
        assertNull(game.shoot(start)) // l'autre est hors de portée
    }

    // ------------------------------------------------------------ Glu

    @Test
    fun `dans la glu un zombie avance au ralenti`() {
        val slowed = zombie(100.0, chasing = true)
        val game = engine(listOf(slowed))
        game.receiveItem(Item.GLUE)
        assertTrue(game.useItem(Item.GLUE, at(100.0)))
        assertFalse(game.useItem(Item.GLUE, at(100.0))) // une seule flaque à la fois
        game.tick(start, silent, 1.0)
        val step = 10.0 / 3.6 * Tuning.GLUE_SPEED_FACTOR
        assertEquals(100.0 - step, GeoMath.distanceMeters(slowed.position, start), 0.01)

        val events = game.tick(start, silent, Tuning.GLUE_DURATION_S)
        assertTrue(events.contains(GameEvent.GlueExpired))
        assertNull(game.glue)
    }

    // ------------------------------------------------------------ Jour et nuit

    @Test
    fun `la nuit les zombies te pistent plus longtemps`() {
        val day = zombie(350.0, chasing = true)
        engine(listOf(day)).tick(start, silent, 0.1)
        assertEquals(ZombieState.WANDERING, day.state) // de jour, perdu au-delà de 300 m

        val night = zombie(350.0, chasing = true)
        engine(listOf(night), GameSettings(Difficulty.NORMAL, period = Period.NIGHT)).tick(start, silent, 0.1)
        assertEquals(ZombieState.CHASING, night.state)
    }

    @Test
    fun `la nuit la horde est moins nombreuse`() {
        val settings = GameSettings(Difficulty.NORMAL, gameRadiusMeters = 1_000.0)
        val day = GameEngine.create(settings, start, Random(1))
        val night = GameEngine.create(settings.copy(period = Period.NIGHT), start, Random(1))
        assertEquals(day.zombies.size * Period.NIGHT.zombieCountFactor, night.zombies.size.toDouble(), 1.0)
        assertEquals(Period.NIGHT, Period.atHour(23))
        assertEquals(Period.NIGHT, Period.atHour(3))
        assertEquals(Period.DAY, Period.atHour(12))
    }

    // ------------------------------------------------------------ Mode lièvre

    @Test
    fun `mode lievre sans zombies, le lievre te depasse si tu t'arretes`() {
        val settings = GameSettings(mode = GameMode.TRAINING, targetPaceSecPerKm = 360)
        val game = GameEngine.create(settings, start, Random(1))
        assertTrue(game.zombies.isEmpty())
        assertTrue(game.remainingObjectives.isEmpty())
        assertNull(game.extraction)

        // Pendant ton avance de départ, il ne bouge pas
        game.tick(start, 0.0, Tuning.PACER_HEAD_START_S)
        assertEquals(0.0, game.pacerDistanceMeters, 1e-9)
        // Immobile ensuite : il te dépasse
        val events = game.tick(start, 0.0, 10.0)
        assertTrue(events.contains(GameEvent.PacerPassedYou))
        assertEquals(-10.0 * 1000 / 360, game.pacerGapMeters, 0.01)
        assertNotNull(game.pacerPosition)
    }

    @Test
    fun `mode lievre, plus rapide que l'allure tu le redoubles`() {
        val game = GameEngine.create(GameSettings(mode = GameMode.TRAINING, targetPaceSecPerKm = 360), start, Random(1))
        game.tick(start, 0.0, Tuning.PACER_HEAD_START_S + 10) // il est devant
        // 5 m/s (3:20 /km) contre 2,78 m/s : on repasse devant
        var east = 0.0
        var passed = false
        repeat(60) {
            east += 5.0
            if (game.tick(at(0.0, east), 18.0, 1.0).contains(GameEvent.YouPassedPacer)) passed = true
        }
        assertTrue(passed)
        assertTrue(game.pacerGapMeters > 0)
    }

    // ------------------------------------------------------------ Scores et badges

    private val utc = ZoneOffset.UTC
    private fun record(
        day: LocalDate, victory: Boolean = true, distance: Double = 1_000.0, mode: GameMode = GameMode.CLASSIC,
        hits: Int = 0, pace: Int = 0,
    ) = GameRecord(
        day.atTime(12, 0).toInstant(utc).toEpochMilli(), victory, 600_000, distance, 3, 3,
        Difficulty.EASY, 500, mode, hits, pace,
    )

    @Test
    fun `nouveaux badges et entrainement qui ne compte pas comme victoire`() {
        val day = LocalDate.of(2026, 12, 2)
        val board = ScoreBoard()
        board.add(record(day, mode = GameMode.TRAINING, distance = 3_500.0, pace = 330), utc)
        assertEquals(0, board.victories)
        var badges = Achievements.unlocked(board, utc)
        assertTrue(Badge.PACER_BEATEN in badges)
        assertFalse(Badge.FIRST_WIN in badges)

        board.add(record(day, distance = 5_200.0, hits = 2), utc)
        badges = Achievements.unlocked(board, utc)
        assertTrue(Badge.ESCAPE_5K in badges)
        assertTrue(Badge.CLOSE_CALL in badges)
        assertFalse(Badge.FLAWLESS in badges)
    }

    @Test
    fun `distance de la semaine du lundi a aujourd'hui`() {
        val wednesday = LocalDate.of(2026, 12, 2)
        val board = ScoreBoard(
            listOf(
                record(LocalDate.of(2026, 11, 29), distance = 9_000.0), // dimanche d'avant
                record(LocalDate.of(2026, 11, 30), distance = 2_000.0), // lundi
                record(wednesday, distance = 1_500.0, mode = GameMode.TRAINING),
            )
        )
        assertEquals(3_500.0, board.weekDistanceMeters(wednesday, utc), 0.01)
    }

    @Test
    fun `l'allure visee du mode lievre est sauvegardee`() {
        val board = ScoreBoard(listOf(record(LocalDate.of(2026, 12, 2), mode = GameMode.TRAINING, pace = 345)))
        val reloaded = ScoreBoard.decode(board.encode())
        assertEquals(board.records, reloaded.records)
        assertEquals(345, reloaded.records.single().paceSecPerKm)
    }

    @Test
    fun `mise en forme de l'allure`() {
        assertEquals("6:00", Format.pace(360))
        assertEquals("4:05", Format.pace(245))
        assertEquals("5:00", Format.averagePace(300_000, 1_000.0))
        assertNull(Format.averagePace(60_000, 50.0))
    }

    @Test
    fun `le plan des rues exclut les voies privees et les parkings`() {
        val query = OverpassClient.buildQuery(start, 2_000)
        assertTrue(query.contains("[\"access\"!~\"^(private|no|"))
        assertTrue(query.contains("parking_aisle"))
    }
}
