package com.example.zombie_map.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class GeoMathTest {

    private val paris = LatLon(48.8566, 2.3522)

    @Test
    fun `un degre de latitude fait environ 111 km`() {
        assertEquals(111_320.0, GeoMath.distanceMeters(LatLon(48.0, 2.0), LatLon(49.0, 2.0)), 1.0)
    }

    @Test
    fun `un degre de longitude retrecit avec la latitude`() {
        // cos(60°) = 0,5 → 1° de longitude ≈ 55,66 km à 60° N
        assertEquals(55_660.0, GeoMath.distanceMeters(LatLon(60.0, 10.0), LatLon(60.0, 11.0)), 50.0)
    }

    @Test
    fun `offset puis distance redonne la bonne distance`() {
        val p = GeoMath.offset(paris, northMeters = 300.0, eastMeters = 400.0)
        assertEquals(500.0, GeoMath.distanceMeters(paris, p), 0.5)
    }

    @Test
    fun `la distance est la meme vers le nord et vers l'est`() {
        val north = GeoMath.offset(paris, northMeters = 200.0, eastMeters = 0.0)
        val east = GeoMath.offset(paris, northMeters = 0.0, eastMeters = 200.0)
        assertEquals(GeoMath.distanceMeters(paris, north), GeoMath.distanceMeters(paris, east), 0.01)
    }

    @Test
    fun `moveTowards avance du pas exact sans depasser la cible`() {
        val target = GeoMath.offset(paris, northMeters = 0.0, eastMeters = 100.0)
        val moved = GeoMath.moveTowards(paris, target, 30.0)
        assertEquals(30.0, GeoMath.distanceMeters(paris, moved), 0.01)
        assertEquals(70.0, GeoMath.distanceMeters(moved, target), 0.01)
        assertEquals(target, GeoMath.moveTowards(moved, target, 500.0))
    }

    @Test
    fun `les points aleatoires restent dans l'anneau`() {
        val random = Random(42)
        repeat(1_000) {
            val d = GeoMath.distanceMeters(paris, GeoMath.randomPointInRing(paris, 50.0, 500.0, random))
            assertTrue("distance hors anneau : $d", d in 49.9..500.1)
        }
    }

    @Test
    fun `le cercle est ferme et a le bon rayon`() {
        val points = GeoMath.circle(paris, 20.0)
        assertEquals(37, points.size)
        assertEquals(points.first().lat, points.last().lat, 1e-12)
        assertEquals(points.first().lon, points.last().lon, 1e-12)
        points.forEach { assertEquals(20.0, GeoMath.distanceMeters(paris, it), 0.01) }
    }
}
