package com.example.zombie_map.map

import android.content.Context
import com.example.zombie_map.game.GeoMath
import com.example.zombie_map.game.LatLon
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import java.util.Locale

/**
 * Télécharge la carte d'une zone pour la consulter sans réseau (comme Organic Maps).
 *
 * Respecte les conditions d'OpenFreeMap : un téléchargement par zone, lancé par le joueur
 * (au démarrage d'une partie), au plus 3 000 ressources. Les tuiles vectorielles s'arrêtant au
 * zoom 14, une zone de jeu ne pèse que quelques dizaines de tuiles.
 */
class OfflineMapDownloader(context: Context, private val styleUrl: String) {

    private val appContext = context.applicationContext
    private val pixelRatio = context.resources.displayMetrics.density

    /** Zone enregistrée dans les métadonnées de la région MapLibre. */
    private class Area(val center: LatLon, val radiusMeters: Double, val savedAtMs: Long) {
        fun covers(other: LatLon, radius: Double) =
            GeoMath.distanceMeters(center, other) + radius <= radiusMeters

        fun encode(): ByteArray =
            String.format(Locale.ROOT, "%.6f;%.6f;%.0f;%d", center.lat, center.lon, radiusMeters, savedAtMs)
                .toByteArray(Charsets.UTF_8)

        companion object {
            fun decode(bytes: ByteArray?): Area? = runCatching {
                val f = String(bytes ?: return null, Charsets.UTF_8).split(';')
                Area(LatLon(f[0].toDouble(), f[1].toDouble()), f[2].toDouble(), f[3].toLong())
            }.getOrNull()
        }
    }

    /** Télécharge la zone si elle n'est pas déjà disponible hors ligne (asynchrone, sans bloquer). */
    fun ensureArea(center: LatLon, radiusMeters: Double) {
        val manager = OfflineManager.getInstance(appContext)
        manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) {
                val known = offlineRegions.orEmpty().mapNotNull { region ->
                    Area.decode(region.metadata)?.let { region to it }
                }
                if (known.any { (_, area) -> area.covers(center, radiusMeters) }) return

                // On garde au plus MAX_AREAS zones : les plus anciennes sont supprimées
                known.sortedByDescending { (_, area) -> area.savedAtMs }
                    .drop(MAX_AREAS - 1)
                    .forEach { (region, _) -> region.delete(IgnoreDelete) }
                download(manager, Area(center, radiusMeters, System.currentTimeMillis()))
            }

            override fun onError(error: String) = Unit
        })
    }

    private fun download(manager: OfflineManager, area: Area) {
        val north = GeoMath.offset(area.center, area.radiusMeters, 0.0).lat
        val south = GeoMath.offset(area.center, -area.radiusMeters, 0.0).lat
        val east = GeoMath.offset(area.center, 0.0, area.radiusMeters).lon
        val west = GeoMath.offset(area.center, 0.0, -area.radiusMeters).lon
        val definition = OfflineTilePyramidRegionDefinition(
            styleUrl, LatLngBounds.from(north, east, south, west), MIN_ZOOM, MAX_ZOOM, pixelRatio,
        )
        manager.createOfflineRegion(definition, area.encode(), object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(offlineRegion: OfflineRegion) {
                offlineRegion.setObserver(object : OfflineRegion.OfflineRegionObserver {
                    override fun onStatusChanged(status: OfflineRegionStatus) {
                        if (status.requiredResourceCount > MAX_RESOURCES) {
                            // Zone anormalement lourde : on abandonne plutôt que d'abuser du service
                            offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE)
                            offlineRegion.delete(IgnoreDelete)
                        } else if (status.isComplete) {
                            offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE)
                        }
                    }

                    override fun onError(error: OfflineRegionError) = Unit
                    override fun mapboxTileCountLimitExceeded(limit: Long) = Unit
                })
                offlineRegion.setDownloadState(OfflineRegion.STATE_ACTIVE)
            }

            override fun onError(error: String) = Unit
        })
    }

    private object IgnoreDelete : OfflineRegion.OfflineRegionDeleteCallback {
        override fun onDelete() = Unit
        override fun onError(error: String) = Unit
    }

    private companion object {
        const val MIN_ZOOM = 10.0
        const val MAX_ZOOM = 16.0 // au-delà de 14, les tuiles vectorielles sont simplement agrandies
        const val MAX_RESOURCES = 3_000L
        const val MAX_AREAS = 5
    }
}
