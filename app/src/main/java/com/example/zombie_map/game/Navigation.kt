package com.example.zombie_map.game

import kotlin.random.Random

/** Façon dont les zombies se déplacent : en suivant les rues, ou en ligne droite (repli). */
interface ZombieNavigator {
    /** true si les zombies suivent le réseau de rues. */
    val followsRoads: Boolean

    /** Appelé une fois par tick, avant de déplacer les zombies. */
    fun beginTick(player: LatLon) {}

    /** Avance un zombie de [stepMeters] vers sa cible (le joueur ou un leurre). */
    fun chase(zombie: Zombie, target: LatLon, stepMeters: Double)

    /** Avance un zombie errant de [stepMeters] autour de son point d'apparition. */
    fun wander(zombie: Zombie, stepMeters: Double)

    /** Le zombie a été déplacé brutalement (repoussé après une morsure). */
    fun onDisplaced(zombie: Zombie) {}
}

/** Repli sans plan des rues : les zombies foncent en ligne droite. */
class StraightNavigator(private val random: Random) : ZombieNavigator {
    override val followsRoads = false

    override fun chase(zombie: Zombie, target: LatLon, stepMeters: Double) {
        zombie.position = GeoMath.moveTowards(zombie.position, target, stepMeters)
    }

    override fun wander(zombie: Zombie, stepMeters: Double) {
        val target = zombie.wanderTarget
            ?: GeoMath.randomPointInRing(zombie.home, 0.0, Tuning.WANDER_RADIUS_M, random)
                .also { zombie.wanderTarget = it }
        zombie.position = GeoMath.moveTowards(zombie.position, target, stepMeters)
        if (zombie.position == target) zombie.wanderTarget = null // arrivé : nouvelle destination
    }
}

/**
 * Les zombies suivent les rues, entièrement sur le téléphone (aucun réseau nécessaire une fois
 * le plan chargé).
 *
 * - Errance : de carrefour en carrefour, au hasard, sans faire demi-tour, autour de leur point d'apparition.
 * - Chasse : chacun suit le [FlowField] (plus court chemin par les rues) jusqu'au point de rue le plus
 *   proche de sa cible (le joueur ou un leurre), puis fonce dessus en ligne droite pour la dernière
 *   ligne droite (moins de [Tuning.DIRECT_CHASE_M], ou cible hors des rues : parc, place…).
 *   Un champ de poursuite est calculé par cible et partagé par toute la horde.
 */
class RoadNavigator(private val graph: RoadGraph, private val random: Random) : ZombieNavigator {
    override val followsRoads = true

    /** Champs de poursuite par point de rue cible, du moins au plus récemment utilisé. */
    private val fields = LinkedHashMap<Int, FlowField>(MAX_FIELDS + 1, 0.75f, true)
    /** Point de rue le plus proche de chaque cible, recalculé à chaque tick. */
    private val roots = HashMap<LatLon, Int>()

    override fun beginTick(player: LatLon) {
        roots.clear()
    }

    private fun rootFor(target: LatLon): Int = roots.getOrPut(target) { graph.nearestNode(target) }

    private fun fieldFor(root: Int): FlowField {
        fields[root]?.let { return it }
        // Réutilise le champ le moins récemment utilisé plutôt que d'en allouer un nouveau
        val field = if (fields.size >= MAX_FIELDS) {
            val oldest = fields.keys.first()
            fields.remove(oldest)!!
        } else {
            FlowField(graph, Tuning.FLOW_MAX_DISTANCE_M)
        }
        field.compute(root)
        fields[root] = field
        return field
    }

    override fun chase(zombie: Zombie, target: LatLon, stepMeters: Double) {
        val root = rootFor(target)
        val field = if (root >= 0) fieldFor(root) else null
        var budget = stepMeters
        repeat(MAX_HOPS) {
            if (budget <= EPSILON) return
            if (field == null || zombie.rushRoot == root ||
                GeoMath.distanceMeters(zombie.position, target) <= Tuning.DIRECT_CHASE_M
            ) {
                zombie.leaveRoad()
                zombie.position = GeoMath.moveTowards(zombie.position, target, budget)
                return
            }
            if (zombie.targetNode < 0) {
                val next = if (zombie.node >= 0) field.nextTowardRoot(zombie.node) else graph.nearestNode(zombie.position)
                if (next < 0) {
                    // Arrivé au point de rue le plus proche de la cible (ou aucun chemin) : dernière ligne droite
                    zombie.rushRoot = root
                    return@repeat
                }
                if (zombie.node < 0) zombie.previousNode = -1
                zombie.targetNode = next
            } else {
                turnAroundIfShorter(zombie, field)
            }
            budget = advance(zombie, budget)
        }
    }

    override fun wander(zombie: Zombie, stepMeters: Double) {
        zombie.rushRoot = -1
        var budget = stepMeters
        repeat(MAX_HOPS) {
            if (budget <= EPSILON) return
            if (zombie.targetNode < 0) {
                zombie.targetNode = if (zombie.node >= 0) pickWanderStep(zombie) else graph.nearestNode(zombie.position)
                if (zombie.targetNode < 0) return
            }
            budget = advance(zombie, budget)
        }
    }

    override fun onDisplaced(zombie: Zombie) {
        zombie.leaveRoad()
        zombie.rushRoot = -1
    }

    /** Au milieu d'un tronçon, fait demi-tour si la cible est plus vite atteinte par l'autre bout. */
    private fun turnAroundIfShorter(zombie: Zombie, field: FlowField) {
        val back = zombie.node
        val ahead = zombie.targetNode
        if (back < 0 || ahead < 0) return
        val viaAhead = GeoMath.distanceMeters(zombie.position, graph.position(ahead)) + field.distanceToRoot(ahead)
        val viaBack = GeoMath.distanceMeters(zombie.position, graph.position(back)) + field.distanceToRoot(back)
        if (viaBack < viaAhead) {
            zombie.node = ahead
            zombie.targetNode = back
        }
    }

    /** Avance vers [Zombie.targetNode] ; s'il est atteint, retourne le reste du pas à parcourir. */
    private fun advance(zombie: Zombie, budget: Double): Double {
        val target = graph.position(zombie.targetNode)
        val dist = GeoMath.distanceMeters(zombie.position, target)
        if (dist > budget) {
            zombie.position = GeoMath.moveTowards(zombie.position, target, budget)
            return 0.0
        }
        zombie.position = target
        zombie.previousNode = zombie.node
        zombie.node = zombie.targetNode
        zombie.targetNode = -1
        return budget - dist
    }

    /** Prochain carrefour d'errance : sans demi-tour, en restant près du point d'apparition. */
    private fun pickWanderStep(zombie: Zombie): Int {
        val node = zombie.node
        val degree = graph.degree(node)
        if (degree == 0) return -1
        var choice = -1
        var seen = 0
        // 1er choix : voisins proches du point d'apparition, sans revenir en arrière (tirage uniforme)
        for (k in 0 until degree) {
            val v = graph.neighbor(node, k)
            if (v == zombie.previousNode) continue
            if (GeoMath.distanceMeters(zombie.home, graph.position(v)) > Tuning.WANDER_RADIUS_M) continue
            seen++
            if (random.nextInt(seen) == 0) choice = v
        }
        if (choice >= 0) return choice
        // Sinon : demi-tour, ou n'importe quel voisin
        return if (zombie.previousNode >= 0) zombie.previousNode else graph.neighbor(node, random.nextInt(degree))
    }

    private companion object {
        const val MAX_HOPS = 16
        const val EPSILON = 1e-6
        /** Joueur + leurre + marge (le point de rue du joueur change en courant). */
        const val MAX_FIELDS = 3
    }
}
