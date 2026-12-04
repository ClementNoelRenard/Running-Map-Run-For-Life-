package com.example.zombie_map.game

import java.util.Locale

/** Mise en forme des temps et distances affichés (HUD, résultat, scores, partage). */
object Format {

    /** « 05:07 », ou « 1:02:05 » au-delà d'une heure. */
    fun duration(ms: Long): String {
        val total = ms.coerceAtLeast(0) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.ROOT, "%02d:%02d", m, s)
    }

    /** « 850 m » sous le kilomètre, sinon « 2,35 km » (séparateur décimal de la langue du téléphone). */
    fun distance(meters: Double, locale: Locale = Locale.getDefault()): String =
        if (meters < 1000) String.format(locale, "%d m", meters.toInt())
        else String.format(locale, "%.2f km", meters / 1000)

    /** Allure « 5:45 » (minutes:secondes par km). */
    fun pace(secondsPerKm: Int): String = String.format(Locale.ROOT, "%d:%02d", secondsPerKm / 60, secondsPerKm % 60)

    /** Allure moyenne d'une course, ou null si trop courte pour être significative. */
    fun averagePace(durationMs: Long, meters: Double): String? {
        if (meters < MIN_PACE_DISTANCE_M || durationMs <= 0) return null
        return pace((durationMs / 1000.0 / (meters / 1000)).toInt())
    }

    private const val MIN_PACE_DISTANCE_M = 100.0
}
