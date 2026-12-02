package com.example.zombie_map.game

import kotlin.random.Random

/**
 * Place zombies, sacs et extraction : sur des points de rue si le plan est connu,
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
}
