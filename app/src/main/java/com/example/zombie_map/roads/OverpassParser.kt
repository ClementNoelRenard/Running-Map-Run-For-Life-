package com.example.zombie_map.roads

import com.example.zombie_map.game.RoadGraph
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.IOException
import java.io.Reader

/** Données OpenStreetMap brutes : nœuds (id, position) et rues (suites d'id de nœuds). */
class OsmData(
    val nodeIds: LongArray,
    val lats: DoubleArray,
    val lons: DoubleArray,
    val ways: List<LongArray>,
) {
    fun toRoadGraph(): RoadGraph = RoadGraph.build(nodeIds, lats, lons, ways)
}

/**
 * Lit une réponse JSON d'Overpass (`out skel`) en flux, sans jamais charger tout le document
 * en mémoire (une grande ville peut peser plusieurs Mo).
 */
object OverpassParser {

    /** Au-delà, la zone est trop dense pour le téléphone : on préfère abandonner. */
    const val MAX_NODES = 400_000

    fun parse(reader: Reader, maxNodes: Int = MAX_NODES): OsmData {
        val ids = LongList()
        val lats = DoubleList()
        val lons = DoubleList()
        val ways = ArrayList<LongArray>()

        JsonReader(reader).use { json ->
            json.beginObject()
            while (json.hasNext()) {
                when (json.nextName()) {
                    "elements" -> readElements(json, ids, lats, lons, ways, maxNodes)
                    // Overpass répond 200 avec une « remark » si la requête a échoué en cours de route
                    "remark" -> {
                        val remark = json.nextString()
                        if (remark.contains("error", ignoreCase = true)) throw IOException("Overpass : $remark")
                    }
                    else -> json.skipValue()
                }
            }
            json.endObject()
        }
        return OsmData(ids.toArray(), lats.toArray(), lons.toArray(), ways)
    }

    private fun readElements(
        json: JsonReader,
        ids: LongList,
        lats: DoubleList,
        lons: DoubleList,
        ways: MutableList<LongArray>,
        maxNodes: Int,
    ) {
        json.beginArray()
        while (json.hasNext()) {
            var type: String? = null
            var id = 0L
            var lat = Double.NaN
            var lon = Double.NaN
            var refs: LongArray? = null

            json.beginObject()
            while (json.hasNext()) {
                when (json.nextName()) {
                    "type" -> type = json.nextString()
                    "id" -> id = json.nextLong()
                    "lat" -> lat = json.nextDouble()
                    "lon" -> lon = json.nextDouble()
                    "nodes" -> refs = readLongs(json)
                    else -> json.skipValue()
                }
            }
            json.endObject()

            when (type) {
                "node" -> if (!lat.isNaN() && !lon.isNaN()) {
                    if (ids.size >= maxNodes) throw IOException("Zone trop dense (plus de $maxNodes points)")
                    ids.add(id)
                    lats.add(lat)
                    lons.add(lon)
                }
                "way" -> refs?.takeIf { it.size >= 2 }?.let { ways += it }
            }
        }
        json.endArray()
    }

    private fun readLongs(json: JsonReader): LongArray {
        if (json.peek() != JsonToken.BEGIN_ARRAY) {
            json.skipValue()
            return LongArray(0)
        }
        val values = LongList()
        json.beginArray()
        while (json.hasNext()) values.add(json.nextLong())
        json.endArray()
        return values.toArray()
    }
}

private class LongList {
    private var data = LongArray(64)
    var size = 0
        private set

    fun add(value: Long) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
    }

    fun toArray(): LongArray = data.copyOf(size)
}

private class DoubleList {
    private var data = DoubleArray(64)
    var size = 0
        private set

    fun add(value: Double) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
    }

    fun toArray(): DoubleArray = data.copyOf(size)
}
