package com.example.zombie_map.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class RoadGraphTest {

    @Test
    fun `un quadrillage donne les bons voisins`() {
        val g = gridGraph(3, 100.0)
        assertEquals(9, g.size)
        assertEquals(12, g.edgeCount)
        assertEquals(2, g.degree(g.nodeAt(0.0, 0.0)))     // coin
        assertEquals(3, g.degree(g.nodeAt(100.0, 0.0)))   // bord
        assertEquals(4, g.degree(g.nodeAt(100.0, 100.0))) // centre
        val center = g.nodeAt(100.0, 100.0)
        for (k in 0 until g.degree(center)) assertEquals(100.0, g.edgeLength(center, k), 0.01)
    }

    @Test
    fun `les rues en double ne creent pas de troncons en double`() {
        val g = graphOf(listOf(0.0 to 0.0, 50.0 to 0.0), intArrayOf(0, 1), intArrayOf(0, 1), intArrayOf(1, 0))
        assertEquals(2, g.size)
        assertEquals(1, g.edgeCount)
    }

    @Test
    fun `seul le plus grand reseau connecte est garde`() {
        val points = (0 until 9).map { (it % 3) * 100.0 to (it / 3) * 100.0 } + listOf(5_000.0 to 0.0, 5_050.0 to 0.0)
        val ways = (0 until 3).map { r -> IntArray(3) { c -> r * 3 + c } } +
            (0 until 3).map { c -> IntArray(3) { r -> r * 3 + c } } +
            listOf(intArrayOf(9, 10)) // bout de rue isolé, loin
        val g = osmOf(points, ways).toRoadGraph()
        assertEquals(9, g.size)
        assertTrue(GeoMath.distanceMeters(g.position(g.nearestNode(pos(5_000.0, 0.0))), pos(5_000.0, 0.0)) > 4_000)
    }

    @Test
    fun `les references inconnues et les ids non tries sont acceptes`() {
        val base = osmOf(listOf(0.0 to 0.0, 100.0 to 0.0, 200.0 to 0.0), listOf(intArrayOf(0, 1, 2)))
        // Ids dans le désordre + une rue qui référence un nœud absent
        val order = intArrayOf(2, 0, 1)
        val g = RoadGraph.build(
            LongArray(3) { base.nodeIds[order[it]] },
            DoubleArray(3) { base.lats[order[it]] },
            DoubleArray(3) { base.lons[order[it]] },
            base.ways + listOf(longArrayOf(base.nodeIds[0], 999_999L)),
        )
        assertEquals(3, g.size)
        assertEquals(2, g.edgeCount)
        assertEquals(2, g.degree(g.nodeAt(100.0, 0.0)))
    }

    @Test
    fun `sans rues le graphe est vide`() {
        val g = osmOf(listOf(0.0 to 0.0), emptyList()).toRoadGraph()
        assertEquals(0, g.size)
        assertEquals(-1, g.nearestNode(ORIGIN))
    }

    @Test
    fun `point de rue le plus proche, meme hors de la zone`() {
        val g = gridGraph(3, 100.0)
        assertEquals(pos(100.0, 0.0), g.position(g.nearestNode(pos(90.0, 10.0))))
        assertEquals(pos(200.0, 100.0), g.position(g.nearestNode(pos(5_000.0, 100.0))))
        assertEquals(pos(0.0, 200.0), g.position(g.nearestNode(pos(-300.0, 900.0))))
    }

    @Test
    fun `point le plus proche correct sur un grand quadrillage`() {
        val g = gridGraph(30, 37.0)
        val random = kotlin.random.Random(5)
        repeat(200) {
            val p = pos(random.nextDouble(-100.0, 1_200.0), random.nextDouble(-100.0, 1_200.0))
            val expected = (0 until g.size).minBy { GeoMath.distanceMeters(p, g.position(it)) }
            assertEquals(
                GeoMath.distanceMeters(p, g.position(expected)),
                GeoMath.distanceMeters(p, g.position(g.nearestNode(p))),
                1e-9,
            )
        }
    }

    @Test
    fun `noeuds dans un anneau`() {
        val g = gridGraph(3, 100.0)
        assertEquals(3, g.nodesInRing(pos(0.0, 0.0), 50.0, 150.0).size)
    }

    @Test
    fun `sauvegarde puis relecture a l'identique`() {
        val g = gridGraph(4, 80.0)
        val bytes = ByteArrayOutputStream().also { DataOutputStream(it).use { out -> g.writeTo(out) } }.toByteArray()
        val copy = RoadGraph.readFrom(DataInputStream(ByteArrayInputStream(bytes)))
        assertEquals(g.size, copy.size)
        for (node in 0 until g.size) {
            assertEquals(g.position(node), copy.position(node))
            assertEquals(g.degree(node), copy.degree(node))
            for (k in 0 until g.degree(node)) assertEquals(g.neighbor(node, k), copy.neighbor(node, k))
        }
    }
}
