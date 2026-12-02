package com.example.zombie_map.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowFieldTest {

    private val grid = gridGraph(5, 100.0)
    private val center = grid.nodeAt(200.0, 200.0)
    private val corner = grid.nodeAt(0.0, 0.0)

    @Test
    fun `chaque carrefour connait le chemin le plus court vers le joueur`() {
        val field = FlowField(grid, 10_000.0)
        field.compute(center)
        assertEquals(0.0, field.distanceToRoot(center), 1e-9)
        assertEquals(-1, field.nextTowardRoot(center))
        assertEquals(400.0, field.distanceToRoot(corner), 0.1)

        // En suivant « next » depuis le coin, on arrive au centre en 4 tronçons
        var node = corner
        var hops = 0
        while (node != center) {
            val next = field.nextTowardRoot(node)
            assertEquals(field.distanceToRoot(node) - 100.0, field.distanceToRoot(next), 0.1)
            node = next
            hops++
        }
        assertEquals(4, hops)
    }

    @Test
    fun `le calcul est limite en distance`() {
        val field = FlowField(grid, 250.0)
        field.compute(corner)
        assertTrue(field.isReachable(grid.nodeAt(200.0, 0.0)))
        assertFalse(field.isReachable(grid.nodeAt(300.0, 0.0)))
        assertEquals(-1, field.nextTowardRoot(grid.nodeAt(300.0, 0.0)))
    }

    @Test
    fun `un nouveau calcul efface l'ancien`() {
        val field = FlowField(grid, 150.0)
        field.compute(corner)
        assertTrue(field.isReachable(grid.nodeAt(100.0, 0.0)))
        field.compute(grid.nodeAt(400.0, 400.0))
        assertFalse(field.isReachable(grid.nodeAt(100.0, 0.0)))
        assertTrue(field.isReachable(grid.nodeAt(300.0, 400.0)))
    }
}
