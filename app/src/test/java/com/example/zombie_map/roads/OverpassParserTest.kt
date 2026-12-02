package com.example.zombie_map.roads

import com.example.zombie_map.game.GeoMath
import com.example.zombie_map.game.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Locale

class OverpassParserTest {

    private fun sample() = javaClass.classLoader!!.getResourceAsStream("overpass_sample.json")!!.reader(Charsets.UTF_8)

    @Test
    fun `lit une vraie reponse Overpass et en fait un reseau de rues`() {
        // Réponse réelle : rues à 120 m autour de (48.8673, 2.3633), Paris
        val data = sample().use { OverpassParser.parse(it) }
        assertEquals(172, data.nodeIds.size)
        assertEquals(27, data.ways.size)

        val graph = data.toRoadGraph()
        assertTrue("taille du réseau : ${graph.size}", graph.size > 50)
        assertTrue(graph.edgeCount >= graph.size - 1) // connexe
        val center = LatLon(48.8673, 2.3633)
        for (node in 0 until graph.size) assertTrue(GeoMath.distanceMeters(center, graph.position(node)) < 1_000)
    }

    @Test(expected = IOException::class)
    fun `une erreur signalee par Overpass est detectee`() {
        val json = """{"version":0.6,"elements":[],"remark":"runtime error: Query timed out in \"query\" at line 1 after 26 seconds."}"""
        OverpassParser.parse(json.reader())
    }

    @Test(expected = IOException::class)
    fun `une zone trop dense est refusee`() {
        sample().use { OverpassParser.parse(it, maxNodes = 10) }
    }

    @Test
    fun `les champs inconnus sont ignores`() {
        val json = """
            {"generator":"x","osm3s":{"a":1},"elements":[
              {"type":"node","id":1,"lat":48.0,"lon":2.0,"tags":{"name":"a"}},
              {"type":"node","id":2,"lat":48.001,"lon":2.0},
              {"type":"way","id":10,"nodes":[1,2],"tags":{"highway":"residential"}},
              {"type":"way","id":11,"nodes":[1]},
              {"type":"relation","id":5,"members":[]}
            ]}
        """.trimIndent()
        val data = OverpassParser.parse(json.reader())
        assertEquals(2, data.nodeIds.size)
        assertEquals(1, data.ways.size)
        assertEquals(2, data.toRoadGraph().size)
    }

    @Test
    fun `la requete utilise des points decimaux meme sur un telephone en francais`() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            val query = OverpassClient.buildQuery(LatLon(48.8673, 2.3633), 2_000)
            assertTrue(query, query.contains("around:2000,48.867300,2.363300"))
            assertTrue(query.contains("\"highway\"~\"^("))
        } finally {
            Locale.setDefault(previous)
        }
    }
}
