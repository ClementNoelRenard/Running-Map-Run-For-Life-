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
        return true
    }
}
