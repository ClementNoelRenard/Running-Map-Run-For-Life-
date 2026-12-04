package com.example.zombie_map.roads

import com.example.zombie_map.game.LatLon
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/** Source du plan des rues (interface pour pouvoir tester le chargement sans réseau). */
fun interface RoadSource {
    fun fetchRoads(center: LatLon, radiusMeters: Int): OsmData
}

/**
 * Télécharge le plan des rues depuis l'API Overpass d'OpenStreetMap (gratuite, sans clé).
 *
 * Les serveurs publics sont souvent saturés : on essaie plusieurs serveurs l'un après l'autre.
 * Une seule requête par zone (le résultat est mis en cache), déclenchée par le joueur.
 */
class OverpassClient(
    private val userAgent: String,
    private val servers: List<String> = DEFAULT_SERVERS,
) : RoadSource {

    override fun fetchRoads(center: LatLon, radiusMeters: Int): OsmData {
        val query = buildQuery(center, radiusMeters)
        var lastError: Exception? = null
        for (server in servers) {
            if (Thread.currentThread().isInterrupted) throw IOException("Annulé")
            try {
                return fetch(server, query)
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw IOException("Aucun serveur Overpass disponible", lastError)
    }

    private fun fetch(server: String, query: String): OsmData {
        val connection = URL(server).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("User-Agent", userAgent)
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            connection.outputStream.use { out ->
                out.write(("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray(Charsets.UTF_8))
            }
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code ($server)")
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { OverpassParser.parse(it) }
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        /**
         * Ordre mesuré le 01/12/2026 sur une zone de 2 km à Paris : le miroir mail.ru répondait en
         * ~26 s, le serveur principal (saturé, qui demande de limiter les usages automatisés) en ~60 s.
         */
        val DEFAULT_SERVERS = listOf(
            "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
            "https://overpass-api.de/api/interpreter",
            "https://overpass.private.coffee/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter",
        )
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 45_000

        /**
         * Rues où un zombie peut marcher (hors autoroutes et voies rapides). Les chemins piétons
         * (footway, path…) sont exclus : ils multiplieraient la taille des données en ville.
         */
        private const val HIGHWAYS = "primary|primary_link|secondary|secondary_link|tertiary|tertiary_link|" +
            "unclassified|residential|living_street|pedestrian|service|road|track"

        /** Voies interdites au public : un sac posé là serait inaccessible. */
        private const val PRIVATE_ACCESS = "private|no|customers|delivery|permit"

        /** Allées privées, parkings et drive : impasses où un sac n'a rien à faire. */
        private const val PRIVATE_SERVICE = "driveway|parking_aisle|drive-through|emergency_access"

        fun buildQuery(center: LatLon, radiusMeters: Int): String = String.format(
            Locale.ROOT,
            "[out:json][timeout:25];way[\"highway\"~\"^(%s)$\"][\"access\"!~\"^(%s)$\"][\"service\"!~\"^(%s)$\"]" +
                "(around:%d,%.6f,%.6f);(._;>;);out skel;",
            HIGHWAYS, PRIVATE_ACCESS, PRIVATE_SERVICE, radiusMeters, center.lat, center.lon,
        )
    }
}
