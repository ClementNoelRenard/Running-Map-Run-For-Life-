package com.example.zombie_map.map

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.location.Location
import androidx.annotation.ColorInt
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.example.zombie_map.R
import com.example.zombie_map.game.GeoMath
import com.example.zombie_map.game.LatLon
import com.example.zombie_map.game.Tuning
import com.example.zombie_map.game.Zombie
import com.example.zombie_map.game.ZombieState
import com.example.zombie_map.game.ZombieType
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponent
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.OnCameraTrackingChangedListener
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.coalesce
import org.maplibre.android.style.expressions.Expression.color
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.exponential
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.switchCase
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionBase
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionColor
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionHeight
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionOpacity
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.fillOutlineColor
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconAnchor
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

/**
 * Tout l'affichage de la carte (MapLibre) : fond sombre, horde, sacs, extraction, tracé du joueur,
 * bâtiments en 3D, suivi caméra et capture pour le partage.
 *
 * L'état affiché est mémorisé ici, pour être réappliqué si le style de carte doit être rechargé
 * (par exemple quand le réseau revient après un démarrage hors ligne).
 */
class GameMap(
    private val context: Context,
    mapView: MapView,
    private val hasLocationPermission: () -> Boolean,
    private val onFollowChanged: (following: Boolean) -> Unit,
) {
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var usingFallbackStyle = false
    private var trackingListenerAdded = false

    // État affiché
    private var bags: List<LatLon> = emptyList()
    private var extraction: LatLon? = null
    private var extractionOpen = false
    private var trail: List<LatLon> = emptyList()
    private var lure: LatLon? = null
    private var glue: LatLon? = null
    private var bonuses: List<LatLon> = emptyList()
    private var pacer: LatLon? = null
    private var lastLocation: Location? = null

    var is3D = false
        private set

    /** Orientation de la carte (degrés, 0 = nord en haut), pour orienter les flèches du HUD. */
    val cameraBearing: Double get() = map?.cameraPosition?.bearing ?: 0.0
    var isFollowing = true
        private set

    init {
        // Style introuvable (premier lancement sans réseau) : fond noir, le jeu reste jouable
        mapView.addOnDidFailLoadingMapListener { if (!usingFallbackStyle) loadStyle(fallback = true) }
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.apply {
                // L'attribution obligatoire est affichée par l'appli (HUD, écran de fin, image partagée)
                setLogoEnabled(false)
                setAttributionEnabled(false)
                setCompassEnabled(false)
            }
            m.moveCamera(CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder().target(LatLng(48.8583, 2.2944)).zoom(ZOOM_2D).build()
            ))
            loadStyle(fallback = false)
        }
    }

    // ------------------------------------------------------------------ Style

    private fun loadStyle(fallback: Boolean) {
        val m = map ?: return
        usingFallbackStyle = fallback
        style = null
        val builder = if (fallback) Style.Builder().fromJson(FALLBACK_STYLE_JSON) else Style.Builder().fromUri(STYLE_URL)
        m.setStyle(builder) { loaded -> onStyleLoaded(loaded) }
    }

    /** Si la carte n'avait pas pu se charger, on retente (le réseau est peut-être revenu). */
    fun retryOnlineStyleIfNeeded() {
        if (usingFallbackStyle) loadStyle(fallback = false)
    }

    private fun onStyleLoaded(s: Style) {
        style = s
        addImages(s)
        addLayers(s)
        activateLocation(s)
        applyState()
        if (isFollowing) follow()
    }

    private fun addImages(s: Style) {
        s.addImage(IMG_BAG, ContextCompat.getDrawable(context, R.drawable.ic_map_bag)!!.toBitmap())
        s.addImage(IMG_EXIT_LOCKED, ContextCompat.getDrawable(context, R.drawable.ic_map_exit_locked)!!.toBitmap())
        s.addImage(IMG_EXIT_OPEN, ContextCompat.getDrawable(context, R.drawable.ic_map_exit_open)!!.toBitmap())
        s.addImage(IMG_LURE, ContextCompat.getDrawable(context, R.drawable.ic_map_lure)!!.toBitmap())
        s.addImage(IMG_BONUS, ContextCompat.getDrawable(context, R.drawable.ic_map_bonus)!!.toBitmap())
    }

    @ColorInt
    private fun paletteColor(@ColorRes res: Int) = ContextCompat.getColor(context, res)

    private fun addLayers(s: Style) {
        val toxic = paletteColor(R.color.toxic)
        val loot = paletteColor(R.color.loot)
        val blood = paletteColor(R.color.blood)

        // Bâtiments en relief (vue 3D), sous les éléments du jeu
        if (s.getSource(BASE_SOURCE) != null) {
            s.addLayer(
                FillExtrusionLayer(LAYER_BUILDINGS_3D, BASE_SOURCE).withSourceLayer("building").withProperties(
                    fillExtrusionColor(BUILDING_COLOR),
                    fillExtrusionHeight(coalesce(get("render_height"), literal(8))),
                    fillExtrusionBase(coalesce(get("render_min_height"), literal(0))),
                    fillExtrusionOpacity(0.6f), // assez transparent pour voir les rues (et la horde) derrière
                    visibility(if (is3D) Property.VISIBLE else Property.NONE),
                )
            )
        }

        s.addSource(GeoJsonSource(SRC_BAG_HALOS, emptyCollection()))
        s.addLayer(FillLayer(SRC_BAG_HALOS, SRC_BAG_HALOS).withProperties(
            fillColor(loot), fillOpacity(0.18f), fillOutlineColor(loot),
        ))

        s.addSource(GeoJsonSource(SRC_EXIT_HALO, emptyCollection()))
        s.addLayer(FillLayer(SRC_EXIT_HALO, SRC_EXIT_HALO).withProperties(
            fillColor(toxic), fillOpacity(0.22f), fillOutlineColor(toxic),
        ))

        // Parcours du joueur : trait vert toxique avec un léger halo
        s.addSource(GeoJsonSource(SRC_TRAIL, emptyCollection()))
        s.addLayer(LineLayer(LAYER_TRAIL_GLOW, SRC_TRAIL).withProperties(
            lineColor(toxic), lineWidth(14f), lineOpacity(0.18f),
            lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        ))
        s.addLayer(LineLayer(SRC_TRAIL, SRC_TRAIL).withProperties(
            lineColor(toxic), lineWidth(4.5f),
            lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        ))

        // Flaque de glu posée par le joueur (sous la horde)
        val glueColor = paletteColor(R.color.glue)
        s.addSource(GeoJsonSource(SRC_GLUE, emptyCollection()))
        s.addLayer(FillLayer(SRC_GLUE, SRC_GLUE).withProperties(
            fillColor(glueColor), fillOpacity(0.3f), fillOutlineColor(glueColor),
        ))

        // Mode lièvre : le lièvre qui court sur ton parcours
        s.addSource(GeoJsonSource(SRC_PACER, emptyCollection()))
        s.addLayer(CircleLayer(SRC_PACER, SRC_PACER).withProperties(
            circleRadius(9f), circleColor(loot), circleStrokeColor(Color.WHITE), circleStrokeWidth(2.5f),
        ))

        // La horde : une couleur par type, cerclée de blanc pour les zombies qui te chassent
        val chasing = eq(get("chasing"), literal(true))
        s.addSource(GeoJsonSource(SRC_ZOMBIES, emptyCollection()))
        s.addLayer(CircleLayer(SRC_ZOMBIES, SRC_ZOMBIES).withProperties(
            circleRadius(interpolate(exponential(1.6), zoom(), stop(13, 3f), stop(16, 5.5f), stop(19, 11f))),
            circleColor(
                switchCase(
                    eq(get("kind"), literal(ZombieType.RUNNER.name)), color(paletteColor(R.color.zombie_runner)),
                    eq(get("kind"), literal(ZombieType.SCREAMER.name)), color(paletteColor(R.color.zombie_screamer)),
                    eq(get("kind"), literal(ZombieType.STALKER.name)), color(paletteColor(R.color.zombie_stalker)),
                    chasing, color(blood),
                    color(paletteColor(R.color.blood_deep)),
                )
            ),
            circleStrokeColor(switchCase(chasing, color(Color.WHITE), color(Color.BLACK))),
            circleStrokeWidth(1.5f),
        ))

        // Leurre posé par le joueur
        s.addSource(GeoJsonSource(SRC_LURE, emptyCollection()))
        s.addLayer(SymbolLayer(SRC_LURE, SRC_LURE).withProperties(
            iconImage(IMG_LURE), iconAllowOverlap(true), iconIgnorePlacement(true),
        ))

        // Caches bonus repérées en courant
        s.addSource(GeoJsonSource(SRC_BONUS, emptyCollection()))
        s.addLayer(SymbolLayer(SRC_BONUS, SRC_BONUS).withProperties(
            iconImage(IMG_BONUS), iconAllowOverlap(true), iconIgnorePlacement(true),
        ))

        s.addSource(GeoJsonSource(SRC_BAGS, emptyCollection()))
        s.addLayer(SymbolLayer(SRC_BAGS, SRC_BAGS).withProperties(
            iconImage(IMG_BAG), iconAllowOverlap(true), iconIgnorePlacement(true),
        ))

        s.addSource(GeoJsonSource(SRC_EXIT, emptyCollection()))
        s.addLayer(SymbolLayer(SRC_EXIT, SRC_EXIT).withProperties(
            iconImage(IMG_EXIT_LOCKED), iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            iconAllowOverlap(true), iconIgnorePlacement(true),
        ))
    }

    /** Réaffiche tout l'état mémorisé (après un (re)chargement du style). */
    private fun applyState() {
        setObjectives(bags)
        setExtraction(extraction, extractionOpen)
        updateTrail(trail)
        setLure(lure)
        setGlue(glue)
        setBonuses(bonuses)
        setPoint(SRC_PACER, pacer)
    }

    // ------------------------------------------------------------------ Position du joueur

    @SuppressLint("MissingPermission") // vérifiée par hasLocationPermission()
    private fun activateLocation(s: Style) {
        val component = map?.locationComponent ?: return
        if (!component.isLocationComponentActivated) {
            val toxic = paletteColor(R.color.toxic)
            // Le joueur : flèche vert toxique entourée d'une onde « sonar »
            val look = LocationComponentOptions.builder(context)
                .gpsDrawable(R.drawable.ic_player_arrow)
                .foregroundTintColor(null)
                .accuracyColor(toxic)
                .accuracyAlpha(0.12f)
                .pulseEnabled(true)
                .pulseColor(toxic)
                .pulseAlpha(0.45f)
                .pulseMaxRadius(40f)
                .pulseSingleDuration(2_200f)
                .build()
            component.activateLocationComponent(
                // Positions fournies par l'appli (un seul GPS pour le jeu et la carte)
                LocationComponentActivationOptions.Builder(context, s)
                    .useDefaultLocationEngine(false)
                    .locationComponentOptions(look)
                    .build()
            )
        }
        if (!trackingListenerAdded) {
            component.addOnCameraTrackingChangedListener(object : OnCameraTrackingChangedListener {
                override fun onCameraTrackingDismissed() = setFollowing(false)
                override fun onCameraTrackingChanged(currentMode: Int) =
                    setFollowing(currentMode != CameraMode.NONE && currentMode != CameraMode.NONE_COMPASS && currentMode != CameraMode.NONE_GPS)
            })
            trackingListenerAdded = true
        }
        enableLocation()
    }

    /** À appeler quand la permission de localisation vient d'être accordée. */
    @SuppressLint("MissingPermission")
    fun enableLocation() {
        val component = readyLocationComponent(requireEnabled = false) ?: return
        if (!hasLocationPermission()) return
        component.isLocationComponentEnabled = true
        component.setRenderMode(RenderMode.GPS) // flèche orientée dans le sens de la course
        lastLocation?.let { component.forceLocationUpdate(it) }
    }

    fun onLocation(location: Location) {
        lastLocation = location
        readyLocationComponent()?.forceLocationUpdate(location)
    }

    private fun readyLocationComponent(requireEnabled: Boolean = true): LocationComponent? {
        val component = map?.locationComponent ?: return null
        if (style == null || !component.isLocationComponentActivated) return null
        if (requireEnabled && !component.isLocationComponentEnabled) return null
        return component
    }

    // ------------------------------------------------------------------ Caméra

    /** La caméra suit le joueur (vue du dessus nord en haut, ou vue 3D dans le sens de la course). */
    fun follow() {
        isFollowing = true
        val component = readyLocationComponent() ?: return
        component.setCameraMode(if (is3D) CameraMode.TRACKING_GPS else CameraMode.TRACKING_GPS_NORTH)
        component.zoomWhileTracking(if (is3D) ZOOM_3D else ZOOM_2D)
        component.tiltWhileTracking(if (is3D) TILT_3D else 0.0)
        onFollowChanged(true)
    }

    private fun setFollowing(following: Boolean) {
        if (isFollowing == following) return
        isFollowing = following
        onFollowChanged(following)
    }

    fun set3D(enabled: Boolean) {
        is3D = enabled
        style?.getLayer(LAYER_BUILDINGS_3D)?.setProperties(visibility(if (enabled) Property.VISIBLE else Property.NONE))
        if (isFollowing) follow()
    }

    // ------------------------------------------------------------------ Éléments du jeu

    fun startGame(objectives: List<LatLon>, extractionPosition: LatLon?) {
        trail = emptyList()
        updateTrail(trail)
        setObjectives(objectives)
        setExtraction(extractionPosition, open = false)
        clearEffects()
        follow()
    }

    /** Efface leurre, glu, caches et lièvre (début et fin de partie). */
    fun clearEffects() {
        setLure(null)
        setGlue(null)
        setBonuses(emptyList())
        setPacer(null)
    }

    /** Leurre posé (null = aucun). À appeler quand il est posé ou expire. */
    fun setLure(position: LatLon?) {
        lure = position
        setPoint(SRC_LURE, position)
    }

    /** Flaque de glu (null = aucune). */
    fun setGlue(position: LatLon?) {
        glue = position
        style?.getSourceAs<GeoJsonSource>(SRC_GLUE)?.setGeoJson(
            FeatureCollection.fromFeatures(listOfNotNull(position?.let { Feature.fromGeometry(circle(it, Tuning.GLUE_RADIUS_M)) }))
        )
    }

    fun setBonuses(positions: List<LatLon>) {
        bonuses = positions
        style?.getSourceAs<GeoJsonSource>(SRC_BONUS)?.setGeoJson(
            FeatureCollection.fromFeatures(positions.map { Feature.fromGeometry(it.toPoint()) })
        )
    }

    /** Position du lièvre (null = pas de lièvre). Appelé à chaque image : ne fait rien si rien n'a bougé. */
    fun setPacer(position: LatLon?) {
        if (position == pacer) return
        pacer = position
        setPoint(SRC_PACER, position)
    }

    private fun setPoint(source: String, position: LatLon?) {
        style?.getSourceAs<GeoJsonSource>(source)?.setGeoJson(
            FeatureCollection.fromFeatures(listOfNotNull(position?.let { Feature.fromGeometry(it.toPoint()) }))
        )
    }

    fun setObjectives(positions: List<LatLon>) {
        bags = positions
        val s = style ?: return
        s.getSourceAs<GeoJsonSource>(SRC_BAGS)?.setGeoJson(
            FeatureCollection.fromFeatures(positions.map { Feature.fromGeometry(it.toPoint()) })
        )
        s.getSourceAs<GeoJsonSource>(SRC_BAG_HALOS)?.setGeoJson(
            FeatureCollection.fromFeatures(positions.map { Feature.fromGeometry(circle(it, Tuning.OBJECTIVE_RADIUS_M)) })
        )
    }

    fun setExtraction(position: LatLon?, open: Boolean) {
        extraction = position
        extractionOpen = open
        val s = style ?: return
        s.getSourceAs<GeoJsonSource>(SRC_EXIT)?.setGeoJson(
            FeatureCollection.fromFeatures(listOfNotNull(position?.let { Feature.fromGeometry(it.toPoint()) }))
        )
        s.getLayer(SRC_EXIT)?.setProperties(iconImage(if (open) IMG_EXIT_OPEN else IMG_EXIT_LOCKED))
        s.getSourceAs<GeoJsonSource>(SRC_EXIT_HALO)?.setGeoJson(
            FeatureCollection.fromFeatures(
                if (open && position != null) listOf(Feature.fromGeometry(circle(position, Tuning.EXTRACTION_RADIUS_M)))
                else emptyList()
            )
        )
    }

    fun updateTrail(points: List<LatLon>) {
        trail = points
        val s = style ?: return
        val features = if (points.size >= 2) listOf(Feature.fromGeometry(LineString.fromLngLats(points.map { it.toPoint() })))
        else emptyList()
        s.getSourceAs<GeoJsonSource>(SRC_TRAIL)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    /** Affiche les zombies visibles à l'écran (et un peu autour) : inutile d'envoyer toute la horde. */
    fun updateZombies(zombies: List<Zombie>) {
        val s = style ?: return
        val m = map ?: return
        val view = m.projection.visibleRegion.latLngBounds
        val marginLat = view.latitudeSpan * 0.25
        val marginLon = view.longitudeSpan * 0.25
        val features = ArrayList<Feature>()
        for (zombie in zombies) {
            val p = zombie.position
            if (p.lat < view.latitudeSouth - marginLat || p.lat > view.latitudeNorth + marginLat) continue
            if (p.lon < view.longitudeWest - marginLon || p.lon > view.longitudeEast + marginLon) continue
            features += Feature.fromGeometry(p.toPoint()).apply {
                addBooleanProperty("chasing", zombie.state == ZombieState.CHASING)
                addStringProperty("kind", zombie.type.name)
            }
            if (features.size >= MAX_VISIBLE_ZOMBIES) break
        }
        s.getSourceAs<GeoJsonSource>(SRC_ZOMBIES)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    fun clearZombies() {
        style?.getSourceAs<GeoJsonSource>(SRC_ZOMBIES)?.setGeoJson(emptyCollection())
    }

    // ------------------------------------------------------------------ Fin de partie

    /** Vue du dessus cadrée sur le parcours, au-dessus de la carte de résultat ([bottomPaddingPx]). */
    fun showResult(points: List<LatLon>, bottomPaddingPx: Int) {
        val m = map ?: return
        clearZombies()
        readyLocationComponent(requireEnabled = false)?.setCameraMode(CameraMode.NONE)
        isFollowing = false
        style?.getLayer(LAYER_BUILDINGS_3D)?.setProperties(visibility(Property.NONE))

        val padding = (48 * context.resources.displayMetrics.density).toInt()
        val bounds = if (points.size >= 2) LatLngBounds.Builder().includes(points.map { it.toLatLng() }).build() else null
        if (bounds != null && (bounds.latitudeSpan > MIN_SPAN_DEG || bounds.longitudeSpan > MIN_SPAN_DEG)) {
            m.easeCamera(
                CameraUpdateFactory.newLatLngBounds(bounds, 0.0, 0.0, padding, padding * 2, padding, bottomPaddingPx + padding),
                CAMERA_ANIMATION_MS,
            )
        } else {
            val target = points.firstOrNull() ?: lastLocation?.let { LatLon(it.latitude, it.longitude) } ?: return
            m.easeCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder().target(target.toLatLng()).zoom(RESULT_ZOOM).tilt(0.0).bearing(0.0)
                        .padding(0.0, 0.0, 0.0, bottomPaddingPx.toDouble()) // visible au-dessus de la carte de résultat
                        .build()
                ),
                CAMERA_ANIMATION_MS,
            )
        }
    }

    /** Retour au menu : la caméra reprend le suivi, les bâtiments 3D reviennent si besoin. */
    fun backToIdle() {
        style?.getLayer(LAYER_BUILDINGS_3D)?.setProperties(visibility(if (is3D) Property.VISIBLE else Property.NONE))
        follow()
    }

    /** Capture de la carte (le rendu OpenGL n'est pas visible par une capture d'écran classique). */
    fun snapshot(onReady: (Bitmap?) -> Unit) {
        val m = map ?: return onReady(null)
        m.snapshot { bitmap -> onReady(bitmap) }
    }

    // ------------------------------------------------------------------ Utilitaires

    private fun LatLon.toPoint(): Point = Point.fromLngLat(lon, lat)
    private fun LatLon.toLatLng() = LatLng(lat, lon)
    private fun circle(center: LatLon, radiusMeters: Double): Polygon =
        Polygon.fromLngLats(listOf(GeoMath.circle(center, radiusMeters).map { it.toPoint() }))

    private fun emptyCollection(): FeatureCollection = FeatureCollection.fromFeatures(emptyList())

    companion object {
        /** Style sombre d'OpenFreeMap (gratuit, sans clé, données OpenStreetMap). */
        const val STYLE_URL = "https://tiles.openfreemap.org/styles/dark"
        private const val BASE_SOURCE = "openmaptiles"

        private const val FALLBACK_STYLE_JSON =
            """{"version":8,"name":"hors-ligne","sources":{},"layers":[{"id":"fond","type":"background","paint":{"background-color":"#0c0c0c"}}]}"""

        private const val LAYER_BUILDINGS_3D = "rm-buildings-3d"
        private const val LAYER_TRAIL_GLOW = "rm-trail-glow"
        private const val SRC_BAG_HALOS = "rm-bag-halos"
        private const val SRC_EXIT_HALO = "rm-exit-halo"
        private const val SRC_TRAIL = "rm-trail"
        private const val SRC_ZOMBIES = "rm-zombies"
        private const val SRC_BAGS = "rm-bags"
        private const val SRC_EXIT = "rm-exit"
        private const val SRC_LURE = "rm-lure"
        private const val SRC_GLUE = "rm-glue"
        private const val SRC_BONUS = "rm-bonus"
        private const val SRC_PACER = "rm-pacer"
        private const val IMG_LURE = "rm-lure"
        private const val IMG_BONUS = "rm-bonus"
        private const val IMG_BAG = "rm-bag"
        private const val IMG_EXIT_LOCKED = "rm-exit-locked"
        private const val IMG_EXIT_OPEN = "rm-exit-open"

        private const val BUILDING_COLOR = 0xFF20261D.toInt()
        private const val MAX_VISIBLE_ZOMBIES = 2_000
        private const val ZOOM_2D = 17.0
        private const val ZOOM_3D = 17.5
        private const val TILT_3D = 50.0
        private const val RESULT_ZOOM = 16.0
        private const val MIN_SPAN_DEG = 0.0001
        private const val CAMERA_ANIMATION_MS = 800
    }
}
