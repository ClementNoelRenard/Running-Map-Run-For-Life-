package com.example.zombie_map.roads

import com.example.zombie_map.game.LatLon
import com.example.zombie_map.game.RoadGraph
import com.example.zombie_map.game.Tuning

/**
 * Fournit le plan des rues d'une partie : depuis le cache si la zone est connue (hors ligne),
 * sinon par téléchargement (une seule requête, puis mise en cache). En cas d'échec, la partie
 * se joue quand même, avec des zombies en ligne droite.
 *
 * Bloquant : à appeler hors du thread principal.
 */
class RoadNetworkLoader(
    private val store: RoadGraphStore,
    private val source: RoadSource,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    sealed interface Result {
        data class Ready(val graph: RoadGraph, val fromCache: Boolean) : Result
        data class Unavailable(val error: Throwable?) : Result
    }

    fun load(center: LatLon, gameRadiusMeters: Double): Result {
        val needed = (gameRadiusMeters + Tuning.ZOMBIE_SPAWN_MARGIN_M + Tuning.ROAD_EXTRA_MARGIN_M)
            .coerceAtMost(Tuning.ROAD_DOWNLOAD_MAX_RADIUS_M)
        val now = clock()

        store.find(center, needed, now)?.let { return Result.Ready(it, fromCache = true) }

        // Zone plus large que nécessaire pour pouvoir rejouer hors ligne aux alentours
        val downloadRadius = needed.coerceAtLeast(Tuning.ROAD_DOWNLOAD_MIN_RADIUS_M)
        return try {
            val graph = source.fetchRoads(center, downloadRadius.toInt()).toRoadGraph()
            if (graph.size == 0) return Result.Unavailable(null)
            runCatching { store.save(graph, center, downloadRadius, now) } // le cache est un bonus
            Result.Ready(graph, fromCache = false)
        } catch (e: Exception) {
            Result.Unavailable(e)
        } catch (e: OutOfMemoryError) {
            Result.Unavailable(e)
        }
    }
}
