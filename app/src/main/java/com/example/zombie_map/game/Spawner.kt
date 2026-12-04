package com.example.zombie_map.game

import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Place zombies, sacs, caches et extraction : sur des points de rue si le plan est connu,
 * sinon n'importe où dans la zone.
 */
class Spawner(roads: RoadGraph?, private val random: Random) {

    private val graph = roads?.takeIf { it.size > 0 }
    val usesRoads: Boolean get() = graph != null

    /**
     * [count] positions dans l'anneau [minMeters, maxMeters] autour de [center], avec le point de rue
     * correspondant (-1 hors réseau). Si [distinct], deux positions ne tombent jamais au même endroit.
     */
    fun positions(center: LatLon, minMeters: Double, maxMeters: Double, count: Int, distinct: Boolean = false): List<Pair<LatLon, Int>> {
        if (count <= 0) return emptyList()
        val g = graph
        if (g != null) {
            val nodes = g.nodesInRing(center, minMeters, maxMeters)
            if (nodes.isNotEmpty() && (!distinct || nodes.size >= count)) {
                val picked = if (distinct) nodes.pickDistinct(count) else List(count) { nodes[random.nextInt(nodes.size)] }
                return picked.map { g.position(it) to it }
            }
        }
        return List(count) { GeoMath.randomPointInRing(center, minMeters, maxMeters, random) to -1 }
    }

    /**
     * Un point que le joueur peut rejoindre depuis [from] : sur une rue, à une distance À PIED (par
     * les rues) comprise entre [minMeters] et [maxMeters], dans la zone de jeu si possible et, si
     * [heading] est donné, plutôt devant lui (à moins de [aheadRad] de sa direction de course).
     * Sans plan des rues : un point au hasard à vol d'oiseau.
     */
    fun reachable(
        from: LatLon,
        minMeters: Double,
        maxMeters: Double,
        zoneCenter: LatLon,
        zoneRadius: Double,
        heading: Double? = null,
        aheadRad: Double = PI / 2,
    ): LatLon {
        val g = graph
        if (g != null) {
            val root = g.nearestNode(from)
            if (root >= 0) {
                val field = FlowField(g, maxMeters)
                field.compute(root)
                // Par les rues entre min et max, sans tomber à deux pas à vol d'oiseau (rue en lacet)
                val all = field.reachedNodes().filter { node ->
                    field.distanceToRoot(node) >= minMeters &&
                        GeoMath.distanceMeters(from, g.position(node)) >= minMeters / 2
                }
                val inZone = all.filter { GeoMath.distanceMeters(zoneCenter, g.position(it)) <= zoneRadius }
                    .ifEmpty { all }
                val ahead = if (heading == null) inZone else inZone.filter {
                    GeoMath.angleBetween(GeoMath.bearingRad(from, g.position(it)), heading) <= aheadRad
                }
                val pool = ahead.ifEmpty { inZone }
                if (pool.isNotEmpty()) return g.position(pool[random.nextInt(pool.size)])
            }
        }
        return randomPointNear(from, minMeters, maxMeters, zoneCenter, zoneRadius, heading, aheadRad)
    }

    /** Sans plan : point au hasard dans l'anneau, dans la zone et devant si possible (quelques essais). */
    private fun randomPointNear(
        from: LatLon, minMeters: Double, maxMeters: Double,
        zoneCenter: LatLon, zoneRadius: Double, heading: Double?, aheadRad: Double,
    ): LatLon {
        var fallback: LatLon? = null
        repeat(RANDOM_TRIES) {
            val candidate = if (heading != null) {
                val bearing = heading + (random.nextDouble() * 2 - 1) * aheadRad
                val min2 = minMeters * minMeters
                val max2 = maxMeters * maxMeters
                GeoMath.destination(from, bearing, sqrt(min2 + random.nextDouble() * (max2 - min2)))
            } else {
                GeoMath.randomPointInRing(from, minMeters, maxMeters, random)
            }
            if (fallback == null) fallback = candidate
            if (GeoMath.distanceMeters(zoneCenter, candidate) <= zoneRadius) return candidate
        }
        return fallback!!
    }

    /**
     * Quartier animé = grosse horde : rapport entre la densité de rues autour de [center] et une
     * densité de référence (racine carrée, bornée). 1 sans plan des rues.
     */
    fun roadDensityFactor(center: LatLon, radiusMeters: Double): Double {
        val g = graph ?: return 1.0
        val nodes = g.nodesInRing(center, 0.0, radiusMeters).size
        val areaKm2 = PI * (radiusMeters / 1000) * (radiusMeters / 1000)
        if (areaKm2 <= 0.0) return 1.0
        val density = nodes / areaKm2
        return sqrt(density / Tuning.ROAD_DENSITY_REFERENCE_PER_KM2)
            .coerceIn(Tuning.ROAD_DENSITY_FACTOR_MIN, Tuning.ROAD_DENSITY_FACTOR_MAX)
    }

    fun zombies(center: LatLon, minMeters: Double, maxMeters: Double, count: Int): List<Zombie> =
        positions(center, minMeters, maxMeters, count).map { (position, node) ->
            Zombie(position, position, speedFactor(), randomType()).apply { this.node = node }
        }

    fun randomType(): ZombieType {
        var roll = random.nextInt(ZombieType.entries.sumOf { it.spawnWeight })
        for (type in ZombieType.entries) {
            if (roll < type.spawnWeight) return type
            roll -= type.spawnWeight
        }
        return ZombieType.WALKER
    }

    private fun speedFactor() =
        Tuning.SPEED_FACTOR_MIN + random.nextDouble() * (Tuning.SPEED_FACTOR_MAX - Tuning.SPEED_FACTOR_MIN)

    /** [count] éléments distincts tirés au hasard (Fisher-Yates partiel). */
    private fun IntArray.pickDistinct(count: Int): List<Int> {
        val pool = copyOf()
        for (i in 0 until count) {
            val j = i + random.nextInt(pool.size - i)
            val tmp = pool[i]; pool[i] = pool[j]; pool[j] = tmp
        }
        return pool.take(count)
    }

    private companion object {
        const val RANDOM_TRIES = 20
    }
}
