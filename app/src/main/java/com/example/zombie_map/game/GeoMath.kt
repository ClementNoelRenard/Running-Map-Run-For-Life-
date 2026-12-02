package com.example.zombie_map.game

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Position GPS en degrés décimaux. Indépendante de la bibliothèque de carte pour rester testable sur JVM. */
data class LatLon(val lat: Double, val lon: Double)

/**
 * Calculs géographiques en MÈTRES.
 *
 * Approximation équirectangulaire : erreur négligeable sur quelques kilomètres (zone de jeu
 * ≤ 5 km). Contrairement à une distance calculée directement en degrés, elle tient compte du
 * fait qu'un degré de longitude rétrécit avec la latitude (≈ 73 km au lieu de 111 km à Paris).
 */
object GeoMath {
    const val METERS_PER_DEGREE_LAT = 111_320.0

    private fun metersPerDegreeLon(lat: Double) = METERS_PER_DEGREE_LAT * cos(Math.toRadians(lat))

    fun distanceMeters(a: LatLon, b: LatLon): Double {
        val north = (b.lat - a.lat) * METERS_PER_DEGREE_LAT
        val east = (b.lon - a.lon) * metersPerDegreeLon((a.lat + b.lat) / 2)
        return hypot(north, east)
    }

    /** Point situé à [northMeters] au nord et [eastMeters] à l'est de [from] (inverse exact de [distanceMeters]). */
    fun offset(from: LatLon, northMeters: Double, eastMeters: Double): LatLon {
        val lat = from.lat + northMeters / METERS_PER_DEGREE_LAT
        return LatLon(lat, from.lon + eastMeters / metersPerDegreeLon((from.lat + lat) / 2))
    }

    /** Point à [distanceMeters] de [from] dans la direction [bearingRad] (0 = nord, sens horaire). */
    fun destination(from: LatLon, bearingRad: Double, distanceMeters: Double) =
        offset(from, distanceMeters * cos(bearingRad), distanceMeters * sin(bearingRad))

    /** Avance de [stepMeters] depuis [from] en direction de [to], sans jamais dépasser la cible. */
    fun moveTowards(from: LatLon, to: LatLon, stepMeters: Double): LatLon {
        val dist = distanceMeters(from, to)
        if (dist <= stepMeters) return to
        val ratio = stepMeters / dist
        return LatLon(from.lat + (to.lat - from.lat) * ratio, from.lon + (to.lon - from.lon) * ratio)
    }

    /** Point aléatoire réparti uniformément (en surface) dans l'anneau [minRadius, maxRadius]. */
    fun randomPointInRing(center: LatLon, minRadiusMeters: Double, maxRadiusMeters: Double, random: Random): LatLon {
        val bearing = random.nextDouble() * 2 * PI
        val min2 = minRadiusMeters * minRadiusMeters
        val max2 = maxRadiusMeters * maxRadiusMeters
        return destination(center, bearing, sqrt(min2 + random.nextDouble() * (max2 - min2)))
    }

    /** Contour fermé d'un cercle (premier point = dernier point), pour dessiner les halos. */
    fun circle(center: LatLon, radiusMeters: Double, segments: Int = 36): List<LatLon> =
        (0..segments).map { i -> destination(center, 2 * PI * i / segments, radiusMeters) }
}
