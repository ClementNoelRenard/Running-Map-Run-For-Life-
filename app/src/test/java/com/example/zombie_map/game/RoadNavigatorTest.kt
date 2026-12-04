package com.example.zombie_map.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt
import kotlin.random.Random

class RoadNavigatorTest {

    /** Fait courir le zombie (pas de [step] m) jusqu'au joueur ; retourne les positions successives. */
    private fun chaseUntilCaught(nav: RoadNavigator, z: Zombie, player: LatLon, step: Double = 2.0): List<LatLon> {
        val trail = ArrayList<LatLon>()
        nav.beginTick(player)
        repeat(2_000) {
            nav.chase(z, player, step)
            trail += z.position
            if (GeoMath.distanceMeters(z.position, player) < 0.01) return trail
        }
        throw AssertionError("Le zombie n'a jamais rattrapé le joueur")
    }

    private fun zombieOn(graph: RoadGraph, node: Int) =
        Zombie(graph.position(node), graph.position(node), 1.0).apply { this.node = node }

    @Test
    fun `un zombie prend le virage au lieu de couper a travers les immeubles`() {
        // Rue en L : A(0,0) → B(300,0) → C(300,300). Le joueur est en C.
        val g = graphOf(listOf(0.0 to 0.0, 300.0 to 0.0, 300.0 to 300.0), intArrayOf(0, 1, 2))
        val player = pos(300.0, 300.0)
        val z = zombieOn(g, g.nodeAt(0.0, 0.0))
        val trail = chaseUntilCaught(RoadNavigator(g, Random(1)), z, player)

        trail.forEach { assertTrue("hors de la rue : $it", g.distanceToStreets(it) < 0.5) }
        assertTrue(trail.minOf { GeoMath.distanceMeters(it, pos(300.0, 0.0)) } < 1.0) // passe par l'angle
        assertEquals(300, trail.size) // 600 m de rue à 2 m par pas (et non 424 m en diagonale)
    }

    @Test
    fun `un zombie contourne les paves de maisons`() {
        val g = gridGraph(4, 100.0)
        val player = pos(300.0, 300.0)
        val z = zombieOn(g, g.nodeAt(0.0, 0.0))
        val trail = chaseUntilCaught(RoadNavigator(g, Random(2)), z, player)
        trail.forEach { assertTrue(g.distanceToStreets(it) < 0.5) }
        assertEquals(300, trail.size) // 600 m (chemin le plus court par les rues)
    }

    @Test
    fun `un joueur hors des rues est rattrape en ligne droite depuis la rue la plus proche`() {
        // Rue A(0,0) – M(100,0) – B(200,0) ; le joueur est dans un parc à 60 m au nord de M
        val g = graphOf(listOf(0.0 to 0.0, 100.0 to 0.0, 200.0 to 0.0), intArrayOf(0, 1, 2))
        val player = pos(100.0, 60.0)
        val z = zombieOn(g, g.nodeAt(0.0, 0.0))
        val trail = chaseUntilCaught(RoadNavigator(g, Random(3)), z, player)
        assertTrue(trail.minOf { GeoMath.distanceMeters(it, pos(100.0, 0.0)) } < 1.0) // rejoint M par la rue
        assertEquals(80, trail.size) // 100 m de rue + 60 m tout droit
    }

    @Test
    fun `un zombie fait demi-tour au milieu d'une rue si c'est plus court`() {
        val g = graphOf(listOf(0.0 to 0.0, 100.0 to 0.0), intArrayOf(0, 1))
        val nav = RoadNavigator(g, Random(4))
        // Le zombie marchait vers B(100,0) et se trouve en (40,0) ; le joueur est en A
        val z = Zombie(pos(40.0, 0.0), pos(0.0, 0.0), 1.0).apply {
            node = g.nodeAt(0.0, 0.0)
            targetNode = g.nodeAt(100.0, 0.0)
        }
        val trail = chaseUntilCaught(nav, z, pos(0.0, 0.0))
        assertEquals(20, trail.size)
    }

    @Test
    fun `l'errance reste sur les rues autour du point d'apparition`() {
        val g = gridGraph(9, 100.0)
        val home = g.nodeAt(400.0, 400.0)
        val z = zombieOn(g, home)
        val nav = RoadNavigator(g, Random(5))
        val visited = HashSet<LatLon>()
        repeat(5_000) {
            nav.wander(z, 1.0)
            assertTrue(g.distanceToStreets(z.position) < 0.5)
            assertTrue(GeoMath.distanceMeters(g.position(home), z.position) <= Tuning.WANDER_RADIUS_M + 0.01)
            if (z.targetNode < 0 && z.node >= 0) visited += g.position(z.node)
            if (z.node >= 0) visited += g.position(z.node)
        }
        assertTrue("le zombie doit se promener", visited.size > 10)
    }

    @Test
    fun `un zombie repousse rejoint la rue`() {
        val g = gridGraph(3, 100.0)
        val z = zombieOn(g, g.nodeAt(100.0, 100.0))
        val nav = RoadNavigator(g, Random(6))
        z.position = pos(150.0, 150.0) // au milieu d'un pâté de maisons
        nav.onDisplaced(z)
        repeat(100) { nav.wander(z, 1.0) }
        assertTrue(g.distanceToStreets(z.position) < 0.5)
    }

    // ------------------------------------------------------------ Partie complète

    @Test
    fun `avec un plan, sacs, extraction et zombies sont sur les rues`() {
        val g = gridGraph(21, 100.0) // 2 km × 2 km
        val start = pos(1_000.0, 1_000.0)
        val settings = GameSettings(Difficulty.NORMAL, gameRadiusMeters = 500.0, objectiveCount = 5)
        val game = GameEngine.create(settings, start, Random(3), g)

        assertTrue(game.followsRoads)
        // Premier sac sur une rue, à 125–300 m PAR LES RUES du départ
        val bag = game.remainingObjectives.single().position
        val bagNode = g.nearestNode(bag)
        assertEquals(0.0, GeoMath.distanceMeters(bag, g.position(bagNode)), 1e-9)
        val field = FlowField(g, 10_000.0).apply { compute(g.nearestNode(start)) }
        assertTrue(field.distanceToRoot(bagNode) in 124.9..300.1)

        // Densité de rues prise en compte (ce quadrillage à 100 m est peu dense : horde réduite)
        val spawnRadius = 500.0 + Tuning.ZOMBIE_SPAWN_MARGIN_M
        val density = Spawner(g, Random(0)).roadDensityFactor(start, spawnRadius)
        assertEquals(Tuning.ROAD_DENSITY_FACTOR_MIN, density, 1e-9)
        assertEquals((GameEngine.zombieCountFor(spawnRadius) * density).roundToInt(), game.zombies.size)
        game.zombies.forEach { assertEquals(it.position, g.position(it.node)) }
    }

    @Test
    fun `sans plan, les zombies vont en ligne droite`() {
        val game = GameEngine.create(GameSettings(), ORIGIN, Random(1))
        assertFalse(game.followsRoads)
    }

    @Test
    fun `en mode rues, un zombie qui entend le joueur le rattrape par les rues`() {
        val g = gridGraph(5, 100.0)
        val player = pos(200.0, 200.0)
        val z = zombieOn(g, g.nodeAt(200.0, 50.0 + 50.0)) // 100 m au sud du joueur, par la rue
        val game = GameEngine(
            GameSettings(Difficulty.NORMAL), listOf(z), listOf(Objective(pos(5_000.0, 0.0))),
            pos(-5_000.0, 0.0), Random(7), RoadNavigator(g, Random(7)),
        )
        var ticks = 0
        while (game.lives == 3 && ticks < 600) {
            game.tick(player, 8.0, 0.1)
            assertTrue(z.state == ZombieState.CHASING)
            ticks++
        }
        assertEquals(2, game.lives)
        // 100 m à 10 km/h (2,78 m/s), morsure à 5 m : environ 34 s
        assertEquals(342.0, ticks.toDouble(), 3.0)
    }
}
