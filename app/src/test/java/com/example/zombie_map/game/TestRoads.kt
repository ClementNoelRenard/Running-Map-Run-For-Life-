package com.example.zombie_map.game

import com.example.zombie_map.roads.OsmData
import kotlin.math.cos
import kotlin.math.sqrt

/** Outils de test : petits quartiers fictifs décrits en mètres (est, nord) autour de [ORIGIN]. */
internal val ORIGIN = LatLon(48.8566, 2.3522)

internal fun pos(east: Double, north: Double, origin: LatLon = ORIGIN) = GeoMath.offset(origin, north, east)

/** Données OSM : points en mètres (est, nord), rues = suites d'indices de points. */
internal fun osmOf(points: List<Pair<Double, Double>>, ways: List<IntArray>, origin: LatLon = ORIGIN): OsmData {
    val ids = LongArray(points.size) { 1000L + it }
    val positions = points.map { (east, north) -> pos(east, north, origin) }
    return OsmData(
        ids,
        DoubleArray(points.size) { positions[it].lat },
        DoubleArray(points.size) { positions[it].lon },
        ways.map { way -> LongArray(way.size) { ids[way[it]] } },
    )
}

internal fun graphOf(points: List<Pair<Double, Double>>, vararg ways: IntArray): RoadGraph =
    osmOf(points, ways.toList()).toRoadGraph()

/** Quadrillage de n×n carrefours espacés de [spacing] m : point (ligne r, colonne c) = (est c·s, nord r·s). */
internal fun gridOsm(n: Int, spacing: Double, origin: LatLon = ORIGIN): OsmData {
    val points = ArrayList<Pair<Double, Double>>()
    for (r in 0 until n) for (c in 0 until n) points += (c * spacing) to (r * spacing)
    val ways = ArrayList<IntArray>()
    for (r in 0 until n) ways += IntArray(n) { c -> r * n + c } // rues est-ouest
    for (c in 0 until n) ways += IntArray(n) { r -> r * n + c } // rues nord-sud
    return osmOf(points, ways, origin)
}

internal fun gridGraph(n: Int, spacing: Double): RoadGraph = gridOsm(n, spacing).toRoadGraph()

/** Nœud du graphe situé au point (est, nord). */
internal fun RoadGraph.nodeAt(east: Double, north: Double): Int = nearestNode(pos(east, north))

/** Distance (m) de [p] au tronçon de rue le plus proche du graphe. */
internal fun RoadGraph.distanceToStreets(p: LatLon): Double {
    var best = Double.MAX_VALUE
    for (node in 0 until size) {
        for (k in 0 until degree(node)) {
            best = minOf(best, distanceToSegmentMeters(p, position(node), position(neighbor(node, k))))
        }
    }
    return best
}

internal fun distanceToSegmentMeters(p: LatLon, a: LatLon, b: LatLon): Double {
    val metersPerDegLon = GeoMath.METERS_PER_DEGREE_LAT * cos(Math.toRadians(a.lat))
    val px = (p.lon - a.lon) * metersPerDegLon
    val py = (p.lat - a.lat) * GeoMath.METERS_PER_DEGREE_LAT
    val bx = (b.lon - a.lon) * metersPerDegLon
    val by = (b.lat - a.lat) * GeoMath.METERS_PER_DEGREE_LAT
    val len2 = bx * bx + by * by
    val t = if (len2 == 0.0) 0.0 else ((px * bx + py * by) / len2).coerceIn(0.0, 1.0)
    val dx = px - t * bx
    val dy = py - t * by
    return sqrt(dx * dx + dy * dy)
}
