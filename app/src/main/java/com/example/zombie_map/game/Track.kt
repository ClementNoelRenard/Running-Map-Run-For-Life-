package com.example.zombie_map.game

/**
 * Parcours du joueur pendant une partie, avec l'heure de chaque point (pour l'export GPX).
 *
 * Un point n'est ajouté que s'il est à plus de [minStepMeters] du précédent : à l'arrêt, le GPS
 * « tremble » de quelques mètres et gonflerait sinon la distance parcourue.
 */
class Track(private val minStepMeters: Double = Tuning.TRACK_MIN_STEP_M) {
    private val _points = ArrayList<LatLon>()
    private val _times = ArrayList<Long>()
    /** Distance cumulée depuis le départ à chaque point. */
    private val cumulative = ArrayList<Double>()

    val points: List<LatLon> get() = _points

    /** Heure (ms depuis 1970) de chaque point de [points]. */
    val times: List<Long> get() = _times

    var distanceMeters = 0.0
        private set

    /** Retourne true si le point a été retenu. */
    fun add(point: LatLon, timeMs: Long = 0L): Boolean {
        val last = _points.lastOrNull()
        if (last != null) {
            val step = GeoMath.distanceMeters(last, point)
            if (step < minStepMeters) return false
            distanceMeters += step
        }
        _points += point
        _times += timeMs
        cumulative += distanceMeters
        return true
    }

    /** Point du parcours situé à [meters] du départ (interpolé entre deux points), ou null si vide. */
    fun pointAt(meters: Double): LatLon? {
        if (_points.isEmpty()) return null
        if (meters <= 0.0) return _points.first()
        if (meters >= distanceMeters) return _points.last()
        // Premier point dont la distance cumulée atteint [meters] (recherche dichotomique)
        var lo = 1
        var hi = cumulative.size - 1
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (cumulative[mid] < meters) lo = mid + 1 else hi = mid
        }
        val a = _points[lo - 1]
        val b = _points[lo]
        val start = cumulative[lo - 1]
        val length = cumulative[lo] - start
        val f = if (length > 0) (meters - start) / length else 0.0
        return LatLon(a.lat + (b.lat - a.lat) * f, a.lon + (b.lon - a.lon) * f)
    }

    /** Direction de course (radians, 0 = nord) sur les [sampleMeters] derniers mètres, ou null. */
    fun heading(sampleMeters: Double): Double? {
        if (_points.size < 2 || distanceMeters < sampleMeters / 2) return null
        val from = pointAt(distanceMeters - sampleMeters) ?: return null
        return GeoMath.bearingRad(from, _points.last())
    }
}
