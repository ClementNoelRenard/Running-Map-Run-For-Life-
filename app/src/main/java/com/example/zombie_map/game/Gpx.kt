package com.example.zombie_map.game

import java.time.Instant
import java.util.Locale

/** Export du parcours au format GPX 1.1 (importable dans Strava, Garmin Connect, Komoot…). */
object Gpx {

    fun write(name: String, points: List<LatLon>, timesMs: List<Long>): String = buildString {
        require(timesMs.size == points.size) { "Une heure par point" }
        val title = escape(name)
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<gpx version="1.1" creator="RunningMap" xmlns="http://www.topografix.com/GPX/1/1">""")
        append("  <metadata><name>").append(title).append("</name>")
        timesMs.firstOrNull { it > 0 }?.let { append("<time>").append(Instant.ofEpochMilli(it)).append("</time>") }
        appendLine("</metadata>")
        append("  <trk><name>").append(title).appendLine("</name><type>running</type>")
        appendLine("    <trkseg>")
        for (i in points.indices) {
            val p = points[i]
            append(String.format(Locale.ROOT, """      <trkpt lat="%.7f" lon="%.7f">""", p.lat, p.lon))
            if (timesMs[i] > 0) append("<time>").append(Instant.ofEpochMilli(timesMs[i])).append("</time>")
            appendLine("</trkpt>")
        }
        appendLine("    </trkseg>")
        appendLine("  </trk>")
        append("</gpx>")
    }

    private fun escape(text: String) = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
