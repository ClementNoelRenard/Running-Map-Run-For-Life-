package com.example.zombie_map.roads

import com.example.zombie_map.game.GeoMath
import com.example.zombie_map.game.LatLon
import com.example.zombie_map.game.ORIGIN
import com.example.zombie_map.game.gridGraph
import com.example.zombie_map.game.gridOsm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class RoadCacheAndLoaderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val day = 24L * 3600 * 1000
    private val now = 1_800_000_000_000L
    private fun store() = RoadGraphStore(tmp.root)
    private fun far(meters: Double) = GeoMath.offset(ORIGIN, 0.0, meters)

    // ------------------------------------------------------------ Cache

    @Test
    fun `une zone enregistree est retrouvee hors ligne`() {
        val graph = gridGraph(4, 100.0)
        store().save(graph, ORIGIN, 2_000.0, now)
        val found = store().find(far(500.0), 1_400.0, now + day)
        assertNotNull(found)
        assertEquals(graph.size, found!!.size)
    }

    @Test
    fun `une zone qui ne couvre pas la partie est ignoree`() {
        store().save(gridGraph(3, 100.0), ORIGIN, 2_000.0, now)
        assertNull(store().find(far(1_500.0), 1_000.0, now)) // déborde de la zone enregistrée
        assertNull(store().find(far(10_000.0), 500.0, now))
    }

    @Test
    fun `une zone trop ancienne est ignoree`() {
        store().save(gridGraph(3, 100.0), ORIGIN, 2_000.0, now)
        assertNull(store().find(ORIGIN, 500.0, now + 61 * day))
    }

    @Test
    fun `seules les 5 zones les plus recentes sont gardees`() {
        val s = store()
        repeat(7) { s.save(gridGraph(3, 100.0), far(it * 10_000.0), 2_000.0, now + it) }
        assertEquals(5, tmp.root.listFiles { f -> f.name.endsWith(".roads") }!!.size)
        assertNull(s.find(far(0.0), 500.0, now + 10))              // la plus ancienne a été supprimée
        assertNotNull(s.find(far(60_000.0), 500.0, now + 10))      // la plus récente est là
    }

    @Test
    fun `un fichier abime est ignore sans planter`() {
        tmp.newFile("area_123.roads").writeText("pas un plan de rues")
        assertNull(store().find(ORIGIN, 500.0, now))
    }

    // ------------------------------------------------------------ Chargeur

    private class FakeSource(val fail: Boolean = false) : RoadSource {
        var calls = 0
        var lastRadius = 0
        override fun fetchRoads(center: LatLon, radiusMeters: Int): OsmData {
            calls++
            lastRadius = radiusMeters
            if (fail) throw IOException("pas de réseau")
            return gridOsm(10, 100.0, center)
        }
    }

    @Test
    fun `premier chargement telecharge, le suivant est hors ligne`() {
        val source = FakeSource()
        val loader = RoadNetworkLoader(store(), source) { now }
        val first = loader.load(ORIGIN, 500.0)
        assertTrue(first is RoadNetworkLoader.Result.Ready && !first.fromCache)
        val second = loader.load(far(300.0), 500.0)
        assertTrue(second is RoadNetworkLoader.Result.Ready && second.fromCache)
        assertEquals(1, source.calls)
    }

    @Test
    fun `le rayon telecharge est elargi pour rejouer aux alentours, mais plafonne`() {
        val source = FakeSource()
        RoadNetworkLoader(store(), source) { now }.load(ORIGIN, 500.0)
        assertEquals(2_000, source.lastRadius)
        RoadNetworkLoader(store(), source) { now }.load(far(50_000.0), 5_000.0)
        assertEquals(3_000, source.lastRadius)
    }

    @Test
    fun `sans reseau ni cache, la partie se joue en ligne droite`() {
        val result = RoadNetworkLoader(store(), FakeSource(fail = true)) { now }.load(ORIGIN, 500.0)
        assertTrue(result is RoadNetworkLoader.Result.Unavailable)
    }

    @Test
    fun `sans reseau mais avec la zone en cache, les rues restent disponibles`() {
        RoadNetworkLoader(store(), FakeSource()) { now }.load(ORIGIN, 500.0)
        val offline = RoadNetworkLoader(store(), FakeSource(fail = true)) { now + day }.load(ORIGIN, 500.0)
        assertTrue(offline is RoadNetworkLoader.Result.Ready && offline.fromCache)
    }
}
