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
}
