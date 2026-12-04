package com.example.zombie_map

import android.Manifest
import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.ColorInt
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.animation.doOnEnd
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import com.example.zombie_map.databinding.ActivityMainBinding
import com.example.zombie_map.databinding.ItemBadgeBinding
import com.example.zombie_map.databinding.ItemScoreBinding
import com.example.zombie_map.databinding.SheetRulesBinding
import com.example.zombie_map.databinding.SheetScoresBinding
import com.example.zombie_map.export.HealthConnectExporter
import com.example.zombie_map.export.RunSummary
import com.example.zombie_map.game.Achievements
import com.example.zombie_map.game.Badge
import com.example.zombie_map.game.DailyChallenge
import com.example.zombie_map.game.Difficulty
import com.example.zombie_map.game.Format
import com.example.zombie_map.game.GameEngine
import com.example.zombie_map.game.GameEvent
import com.example.zombie_map.game.GameMode
import com.example.zombie_map.game.GameRecord
import com.example.zombie_map.game.GameSettings
import com.example.zombie_map.game.GeoMath
import com.example.zombie_map.game.Gpx
import com.example.zombie_map.game.Item
import com.example.zombie_map.game.LatLon
import com.example.zombie_map.game.Period
import com.example.zombie_map.game.Progression
import com.example.zombie_map.game.Rank
import com.example.zombie_map.game.ScoreBoard
import com.example.zombie_map.game.Tuning
import com.example.zombie_map.game.ZombieState
import com.example.zombie_map.map.GameMap
import com.example.zombie_map.map.MapHttp
import com.example.zombie_map.map.OfflineMapDownloader
import com.example.zombie_map.roads.OverpassClient
import com.example.zombie_map.roads.RoadGraphStore
import com.example.zombie_map.roads.RoadNetworkLoader
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.slider.Slider
import org.maplibre.android.MapLibre
import java.io.File
import java.io.FileOutputStream
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Écran unique du jeu : menu, carte, HUD, pause et fin de partie.
 * Les règles sont dans [GameEngine], l'affichage de la carte dans [GameMap] ;
 * cette classe orchestre l'interface, le GPS et le cycle de vie.
 * Pendant une partie, [GameService] la garde active écran éteint (« mode poche »).
 */
class MainActivity : AppCompatActivity(), LocationListener {

    private enum class EndReason { VICTORY, DEAD, ABANDONED }

    private lateinit var binding: ActivityMainBinding
    private lateinit var gameMap: GameMap
    private lateinit var offlineMaps: OfflineMapDownloader
    private lateinit var locationManager: LocationManager
    private lateinit var vibrator: Vibrator
    private lateinit var scoreRepository: ScoreRepository
    private lateinit var scoreBoard: ScoreBoard

    // Position du joueur (un seul GPS pour le jeu, la vitesse et la carte)
    private var lastLocation: Location? = null
    private var lastGpsFixAt = 0L
    private var playerSpeedKmh = 0.0

    // Partie en cours
    private var engine: GameEngine? = null
    private var gameRunning = false
    private var isPaused = false
    private var elapsedMs = 0L
    private var lastTickAt = 0L
    private var gameStartedAtMs = 0L
    private var lastRecord: GameRecord? = null
    private var lastRun: RunSummary? = null
    private var drawnTrailPoints = 0
    private var huntedCount = 0
    /** La partie continue écran éteint (service au premier plan démarré). */
    private var pocketMode = false
    /** Écran visible : inutile de redessiner la carte quand il est éteint. */
    private var screenVisible = false
    private var lastPulseAt = 0L

    // Animations du HUD
    private var livesBlink: Animator? = null
    private var noisePulse: Animator? = null
    private val hideBanner = Runnable { binding.txtBanner.animate().alpha(0f).setDuration(300).withEndAction { binding.txtBanner.isVisible = false } }

    // Plan des rues (chargé en arrière-plan au lancement d'une partie)
    private lateinit var roadLoader: RoadNetworkLoader
    private val roadExecutor = Executors.newSingleThreadExecutor()
    private var loadTicket = 0
    private var prefetchedAround: LatLon? = null
    private var pendingStart: LatLon? = null
    private var pendingSettings: GameSettings? = null
    /** Tirage imposé (défi du jour) ou null (partie au hasard). */
    private var pendingSeed: Long? = null

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    private val permissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (hasFineLocation()) startLocationTracking() else toast(R.string.toast_permission_needed, long = true)
    }

    /** Notification de partie en cours (Android 13+) : demandée une fois, facultative. */
    private val notificationRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val healthExporter = HealthConnectExporter(this) { message -> toast(message, long = true) }

    /** Choix de l'emplacement du fichier GPX (null = annulé). */
    private val gpxFileRequest = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/gpx+xml")
    ) { uri -> uri?.let { writeGpx(it) } }

    /**
     * En jeu, retour = pause (au lieu de quitter et perdre la partie).
     * Pendant le chargement, retour = annuler. Sur l'écran de fin, retour = menu.
     */
    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            when {
                binding.loadingOverlay.isVisible -> cancelLoading()
                binding.resultContainer.isVisible -> backToMenu()
                gameRunning && !isPaused -> togglePause()
            }
        }
    }

    // ------------------------------------------------------------------ Cycle de vie

    override fun onCreate(savedInstanceState: Bundle?) {
        // Barres système toujours claires sur fond sombre (même si le téléphone est en mode clair)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)

        // MapLibre doit être initialisé AVANT d'inflater la MapView
        MapLibre.getInstance(applicationContext)
        MapHttp.install(userAgent())

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.map.onCreate(savedInstanceState)

        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        vibrator = obtainVibrator()
        scoreRepository = ScoreRepository(this)
        scoreBoard = scoreRepository.load()
        roadLoader = RoadNetworkLoader(
            store = RoadGraphStore(File(filesDir, "roads")),
            source = OverpassClient(userAgent = userAgent()),
        )
        offlineMaps = OfflineMapDownloader(this, GameMap.STYLE_URL)
        gameMap = GameMap(
            context = this,
            mapView = binding.map,
            hasLocationPermission = ::hasFineLocation,
            onFollowChanged = { following -> binding.btnRecenter.isVisible = gameRunning && !following },
        )

        setupInsets()
        setupMenu()
        setupHud()
        setupResultScreen()
        onBackPressedDispatcher.addCallback(this, backCallback)

        if (prefs.getBoolean(PREF_VIEW_3D, false)) setView3D(true)
        if (hasFineLocation()) startLocationTracking() else requestLocationPermission()
    }

    override fun onStart() {
        super.onStart()
        binding.map.onStart()
        screenVisible = true
    }

    override fun onResume() {
        super.onResume()
        binding.map.onResume()
        if (hasFineLocation()) requestLocationUpdates()
        if (!gameRunning) onMenuSettingsChanged() // le défi du jour et le jour/nuit ont pu changer
    }

    override fun onPause() {
        if (gameRunning) {
            // Mode poche : la partie continue. Sans lui (service refusé), on met en pause pour que
            // les zombies n'avancent pas vers une position GPS figée.
            if (!pocketMode && !isPaused) togglePause()
        } else {
            locationManager.removeUpdates(this)
        }
        binding.map.onPause()
        super.onPause()
    }

    override fun onStop() {
        screenVisible = false
        binding.map.onStop()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        binding.map.onSaveInstanceState(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() {
        @Suppress("DEPRECATION")
        super.onLowMemory()
        binding.map.onLowMemory()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        roadExecutor.shutdownNow()
        livesBlink?.cancel()
        noisePulse?.cancel()
        locationManager.removeUpdates(this)
        if (gameRunning) GameService.stop(this)
        binding.map.onDestroy()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ Mise en place

    private fun userAgent() = "RunningMap/${BuildConfig.VERSION_NAME} (Android; ${BuildConfig.APPLICATION_ID})"

    private fun setupInsets() {
        binding.menuContent.padForSystemBars(top = true, bottom = true, sides = true)
        binding.topControls.padForSystemBars(top = true, sides = true)
        binding.bottomHud.padForSystemBars(bottom = true, sides = true)
        binding.resultButtons.padForSystemBars(bottom = true, sides = true)
        binding.pauseOverlay.padForSystemBars(top = true, bottom = true)
        binding.loadingOverlay.padForSystemBars(top = true, bottom = true)
    }

    /** Ajoute la taille des barres système au padding défini dans le XML (sans l'accumuler). */
    private fun View.padForSystemBars(top: Boolean = false, bottom: Boolean = false, sides: Boolean = false) {
        val initialLeft = paddingLeft
        val initialTop = paddingTop
        val initialRight = paddingRight
        val initialBottom = paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.updatePadding(
                left = initialLeft + if (sides) bars.left else 0,
                top = initialTop + if (top) bars.top else 0,
                right = initialRight + if (sides) bars.right else 0,
                bottom = initialBottom + if (bottom) bars.bottom else 0,
            )
            insets
        }
    }

    private fun setupMenu() {
        // Les derniers réglages choisis sont retrouvés au lancement
        binding.toggleMode.check(
            when (prefs.getString(PREF_MODE, null)) {
                GameMode.SURVIVAL.name -> R.id.btnModeSurvival
                GameMode.DAILY.name -> R.id.btnModeDaily
                GameMode.TRAINING.name -> R.id.btnModeTraining
                else -> R.id.btnModeClassic
            }
        )
        binding.toggleDifficulty.check(
            when (prefs.getString(PREF_DIFFICULTY, null)) {
                Difficulty.NORMAL.name -> R.id.btnNormal
                Difficulty.HARD.name -> R.id.btnHard
                else -> R.id.btnEasy
            }
        )
        binding.seekRadius.restoreValue(prefs.getFloat(PREF_RADIUS, binding.seekRadius.value))
        binding.seekObjectives.restoreValue(prefs.getFloat(PREF_BAGS, binding.seekObjectives.value))
        binding.seekPace.restoreValue(prefs.getFloat(PREF_PACE, binding.seekPace.value))

        binding.toggleMode.addOnButtonCheckedListener { _, _, isChecked -> if (isChecked) onMenuSettingsChanged() }
        binding.toggleDifficulty.addOnButtonCheckedListener { _, _, isChecked -> if (isChecked) onMenuSettingsChanged() }
        binding.seekRadius.addOnChangeListener { _, _, _ -> onMenuSettingsChanged() }
        binding.seekObjectives.addOnChangeListener { _, _, _ -> onMenuSettingsChanged() }
        binding.seekPace.addOnChangeListener { _, _, _ -> onMenuSettingsChanged() }
        binding.seekPace.setLabelFormatter { Format.pace(it.toInt()) }
        onMenuSettingsChanged()

        binding.btnPlay.setOnClickListener { startGame() }
        binding.btnScores.setOnClickListener { showScoresSheet() }
        binding.btnRules.setOnClickListener { showRulesSheet() }
        binding.btnSkipLoading.setOnClickListener { skipLoading() }
    }

    /** Valeur enregistrée, recalée sur les crans du curseur (sinon le Slider plante). */
    private fun Slider.restoreValue(saved: Float) {
        val steps = ((saved - valueFrom) / stepSize).roundToInt()
        value = (valueFrom + steps * stepSize).coerceIn(valueFrom, valueTo)
    }

    private fun selectedMode() = when (binding.toggleMode.checkedButtonId) {
        R.id.btnModeSurvival -> GameMode.SURVIVAL
        R.id.btnModeDaily -> GameMode.DAILY
        R.id.btnModeTraining -> GameMode.TRAINING
        else -> GameMode.CLASSIC
    }

    private fun currentPeriod() = Period.atHour(LocalTime.now().hour)

    private fun onMenuSettingsChanged() {
        val mode = selectedMode()
        binding.lblModeHint.setText(
            when (mode) {
                GameMode.CLASSIC -> R.string.mode_classic_hint
                GameMode.SURVIVAL -> R.string.mode_survival_hint
                GameMode.DAILY -> R.string.mode_daily_hint
                GameMode.TRAINING -> R.string.mode_training_hint
            }
        )
        binding.dailySection.isVisible = mode == GameMode.DAILY
        binding.trainingSection.isVisible = mode == GameMode.TRAINING
        binding.difficultySection.isVisible = mode == GameMode.CLASSIC || mode == GameMode.SURVIVAL
        binding.zoneSection.isVisible = mode == GameMode.CLASSIC || mode == GameMode.SURVIVAL
        binding.bagsSection.isVisible = mode == GameMode.CLASSIC
        binding.lblPeriod.isVisible = mode.hasZombies
        if (mode == GameMode.DAILY) showDailyChallenge()

        val settings = readMenuSettings()
        binding.lblRadius.text = formatRadius(settings.gameRadiusMeters.toInt())
        binding.lblObjectives.text = formatInt(settings.objectiveCount)
        binding.lblDifficultyHint.setText(
            when (settings.difficulty) {
                Difficulty.EASY -> R.string.difficulty_easy_hint
                Difficulty.NORMAL -> R.string.difficulty_normal_hint
                Difficulty.HARD -> R.string.difficulty_hard_hint
            }
        )
        binding.lblPace.text = getString(R.string.pace_value, Format.pace(settings.targetPaceSecPerKm))
        binding.lblPaceHint.text = getString(
            R.string.pace_hint, 3600.0 / settings.targetPaceSecPerKm, Tuning.PACER_HEAD_START_S.toInt(),
        )
        val night = settings.period == Period.NIGHT
        binding.lblPeriod.setText(if (night) R.string.period_night else R.string.period_day)
        binding.lblPeriod.setStartIcon(if (night) R.drawable.ic_moon else R.drawable.ic_sun, color(R.color.loot), sizeDp = 20)

        updateMenuRecord()
        updateRank()
        updateWeekly()
        prefs.edit {
            putString(PREF_MODE, mode.name)
            putString(PREF_DIFFICULTY, selectedDifficulty().name)
            putFloat(PREF_RADIUS, binding.seekRadius.value)
            putFloat(PREF_BAGS, binding.seekObjectives.value)
            putFloat(PREF_PACE, binding.seekPace.value)
        }
    }

    private fun showDailyChallenge() {
        val today = LocalDate.now()
        val challenge = DailyChallenge.forDate(today).settings
        binding.lblDailyTitle.text = getString(R.string.daily_title, today.format(DateTimeFormatter.ofPattern("dd/MM")))
        binding.lblDailyDetails.text = getString(
            R.string.daily_details,
            difficultyLabel(challenge.difficulty), formatRadius(challenge.gameRadiusMeters.toInt()), challenge.objectiveCount,
        )
        val streak = scoreBoard.dailyStreak(today)
        binding.lblDailyStreak.text = if (streak > 0) resources.getQuantityString(R.plurals.daily_streak, streak, streak)
        else getString(R.string.daily_no_streak)
    }

    private fun selectedDifficulty() = when (binding.toggleDifficulty.checkedButtonId) {
        R.id.btnNormal -> Difficulty.NORMAL
        R.id.btnHard -> Difficulty.HARD
        else -> Difficulty.EASY
    }

    private fun readMenuSettings(): GameSettings = when (val mode = selectedMode()) {
        GameMode.DAILY -> DailyChallenge.forDate(LocalDate.now()).settings.copy(period = currentPeriod())
        else -> GameSettings(
            difficulty = selectedDifficulty(),
            gameRadiusMeters = binding.seekRadius.value.toDouble(),
            objectiveCount = binding.seekObjectives.value.toInt(),
            mode = mode,
            period = currentPeriod(),
            targetPaceSecPerKm = binding.seekPace.value.toInt(),
        )
    }

    private fun setupHud() {
        binding.btnPause.setOnClickListener { togglePause() }
        binding.btnResume.setOnClickListener { togglePause() }
        binding.slideStop.onConfirmed = { endGame(EndReason.ABANDONED) }
        binding.btnRecenter.setOnClickListener { gameMap.follow() }
        binding.btnView3d.setOnClickListener { setView3D(!gameMap.is3D) }
        binding.btnLure.setOnClickListener { useItem(Item.LURE) }
        binding.btnAdrenaline.setOnClickListener { useItem(Item.ADRENALINE) }
        binding.btnGlue.setOnClickListener { useItem(Item.GLUE) }
        binding.btnShove.setOnClickListener { shove() }
        binding.btnShoot.setOnClickListener { shoot() }
        binding.txtHunted.setStartIcon(R.drawable.ic_skull, color(R.color.ink))
        binding.resultRecord.setStartIcon(R.drawable.ic_trophy, color(R.color.loot))
        binding.resultBadges.setStartIcon(R.drawable.ic_trophy, color(R.color.toxic))
    }

    private fun setupResultScreen() {
        binding.btnShare.setOnClickListener { shareGameResult() }
        binding.btnBackToMenu.setOnClickListener { backToMenu() }
        binding.btnExportGpx.setOnClickListener { exportGpx() }
        binding.btnExportHealth.setOnClickListener { lastRun?.let { healthExporter.export(it) } }
    }

    private fun setView3D(enabled: Boolean) {
        gameMap.set3D(enabled)
        // Le bouton propose l'autre vue
        binding.btnView3d.setText(if (enabled) R.string.hud_2d else R.string.hud_3d)
        prefs.edit { putBoolean(PREF_VIEW_3D, enabled) }
    }

    // ------------------------------------------------------------------ GPS

    private fun hasFineLocation() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestLocationPermission() {
        // Depuis Android 12, la position précise se demande avec la position approximative
        permissionRequest.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        )
    }

    /** Une seule fois : la notification permet de revenir à la partie quand l'écran est éteint. */
    private fun requestNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (prefs.getBoolean(PREF_NOTIF_ASKED, false)) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        prefs.edit { putBoolean(PREF_NOTIF_ASKED, true) }
        notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun startLocationTracking() {
        gameMap.enableLocation()
        seedLastKnownLocation()
        requestLocationUpdates()
    }

    /**
     * GPS (précis, avec la vitesse) + réseau (premier point rapide en intérieur).
     * Distance minimale 0 : même immobile, le joueur reçoit une position (et une vitesse nulle)
     * chaque seconde, sinon la vitesse resterait bloquée sur « bruyant » à l'arrêt.
     */
    @SuppressLint("MissingPermission") // vérifiée par hasFineLocation()
    private fun requestLocationUpdates() {
        if (!hasFineLocation()) return
        for ((provider, intervalMs) in listOf(LocationManager.GPS_PROVIDER to 1_000L, LocationManager.NETWORK_PROVIDER to 5_000L)) {
            try {
                locationManager.requestLocationUpdates(provider, intervalMs, 0f, this)
            } catch (e: IllegalArgumentException) {
                // Fournisseur absent sur cet appareil
            }
        }
    }

    /** Affiche tout de suite la dernière position connue si elle est récente. */
    @SuppressLint("MissingPermission")
    private fun seedLastKnownLocation() {
        if (!hasFineLocation()) return
        val candidates = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).mapNotNull {
            runCatching { locationManager.getLastKnownLocation(it) }.getOrNull()
        }
        candidates.filter { ageMs(it) < FRESH_LOCATION_MS }.minByOrNull { ageMs(it) }?.let { onLocationChanged(it) }
    }

    override fun onLocationChanged(location: Location) {
        val now = SystemClock.elapsedRealtime()
        if (location.provider == LocationManager.GPS_PROVIDER) {
            lastGpsFixAt = now
            playerSpeedKmh = if (location.hasSpeed()) location.speed * 3.6 else 0.0
        } else if (now - lastGpsFixAt < GPS_PRIORITY_MS) {
            return // le GPS répond : on ignore les positions réseau, moins précises
        }
        lastLocation = location
        gameMap.onLocation(location)
        if (gameRunning) updateSpeedHud() else freshPlayerPosition()?.let { prefetchRoads(it) }
    }

    /**
     * Télécharge le plan des rues dès que la position est connue dans le menu (une fois par zone,
     * ensuite en cache) : au moment de jouer, il est en général déjà prêt.
     */
    private fun prefetchRoads(position: LatLon) {
        if (binding.loadingOverlay.isVisible) return
        val last = prefetchedAround
        if (last != null && GeoMath.distanceMeters(last, position) < PREFETCH_MOVE_M) return
        prefetchedAround = position
        val radius = readMenuSettings().gameRadiusMeters
        roadExecutor.execute { roadLoader.load(position, radius) } // résultat mis en cache
    }

    // Méthodes abstraites sur Android 8 à 10 (API < 30) : les supprimer ferait planter l'app.
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    private fun ageMs(location: Location) = (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000

    /** Dernière position connue du joueur (en jeu : même ancienne, la partie ne doit jamais se figer). */
    private fun playerPosition(): LatLon? = lastLocation?.let { LatLon(it.latitude, it.longitude) }

    /** Position récente, exigée pour démarrer une partie au bon endroit. */
    private fun freshPlayerPosition(): LatLon? =
        lastLocation?.takeIf { ageMs(it) < FRESH_LOCATION_MS }?.let { LatLon(it.latitude, it.longitude) }

    // ------------------------------------------------------------------ Partie

    private fun startGame() {
        if (!hasFineLocation()) {
            requestLocationPermission()
            return
        }
        val start = freshPlayerPosition()
        if (start == null) {
            val gpsOn = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
            toast(if (gpsOn) R.string.toast_waiting_gps else R.string.toast_gps_disabled)
            return
        }

        val settings = readMenuSettings()
        pendingStart = start
        pendingSettings = settings
        pendingSeed = if (settings.mode == GameMode.DAILY) DailyChallenge.forDate(LocalDate.now()).seed else null
        requestNotificationPermissionOnce()

        // Carte de la zone pour le hors-ligne (en tâche de fond, sans bloquer)
        gameMap.retryOnlineStyleIfNeeded()
        offlineMaps.ensureArea(start, (settings.gameRadiusMeters + OFFLINE_MAP_MARGIN_M).coerceIn(OFFLINE_MAP_MIN_RADIUS_M, OFFLINE_MAP_MAX_RADIUS_M))

        // Mode lièvre : pas de zombies, donc pas besoin du plan des rues
        if (!settings.mode.hasZombies) {
            launchGame(start, settings, roads = null)
            return
        }

        // Plan des rues : depuis le cache (hors ligne) ou téléchargé, en arrière-plan
        binding.loadingOverlay.isVisible = true
        backCallback.isEnabled = true
        val ticket = ++loadTicket
        roadExecutor.execute {
            val result = roadLoader.load(start, settings.gameRadiusMeters)
            runOnUiThread {
                // Ignoré si le joueur a passé/annulé entre-temps (le plan reste quand même en cache)
                if (ticket == loadTicket && !isDestroyed) launchGame(start, settings, result)
            }
        }
    }

    private fun skipLoading() {
        val start = pendingStart ?: return
        val settings = pendingSettings ?: return
        loadTicket++
        launchGame(start, settings, roads = null)
    }

    private fun cancelLoading() {
        loadTicket++
        binding.loadingOverlay.isVisible = false
        backCallback.isEnabled = false
    }

    private fun launchGame(start: LatLon, settings: GameSettings, roads: RoadNetworkLoader.Result?) {
        binding.loadingOverlay.isVisible = false
        val ready = roads as? RoadNetworkLoader.Result.Ready
        val random = pendingSeed?.let { Random(it) } ?: Random.Default
        val game = GameEngine.create(settings, start, random, ready?.graph)
        engine = game
        drawnTrailPoints = 0
        gameMap.startGame(game.remainingObjectives.map { it.position }, game.extraction)

        elapsedMs = 0L
        lastTickAt = SystemClock.elapsedRealtime()
        gameStartedAtMs = System.currentTimeMillis()
        isPaused = false
        gameRunning = true
        huntedCount = 0
        lastPulseAt = 0L
        binding.txtHunted.isVisible = false
        binding.txtEffects.isVisible = false
        binding.targetPill.isVisible = false
        setupHudForMode(settings.mode)
        updateHud()
        updateSpeedHud()
        binding.txtTimer.text = Format.duration(0L)

        binding.btnRecenter.isVisible = false
        binding.menuContainer.isVisible = false
        binding.resultContainer.isVisible = false
        binding.pauseOverlay.isVisible = false
        binding.gameUIContainer.isVisible = true
        backCallback.isEnabled = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        handler.removeCallbacks(gameLoop)
        handler.post(gameLoop)
        // Mode poche : la partie continue écran éteint. Plan chargé pendant que le joueur était sur
        // une autre appli : on démarre en pause (le service démarrera à la reprise).
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) pocketMode = GameService.start(this)
        else togglePause()

        when (settings.mode) {
            GameMode.TRAINING -> showBanner(
                getString(R.string.banner_training_start, Format.pace(settings.targetPaceSecPerKm)), R.color.loot,
            )
            else -> {
                val roadsInfo = when {
                    ready == null -> R.string.mode_straight
                    ready.fromCache -> R.string.mode_roads_offline
                    else -> R.string.mode_roads
                }
                val headline = if (settings.mode == GameMode.SURVIVAL) getString(R.string.banner_survival_start)
                else getString(R.string.toast_game_start, settings.objectiveCount)
                showBanner(headline, R.color.loot, subtitle = getString(roadsInfo))
            }
        }
    }

    /** Le bas de l'écran change en mode lièvre : pas de vies, l'écart avec le lièvre à la place des sacs. */
    private fun setupHudForMode(mode: GameMode) {
        val training = mode == GameMode.TRAINING
        binding.livesColumn.isVisible = !training
        binding.lblObjectivesCaption.setText(if (training) R.string.caption_pacer else R.string.caption_bags)
        binding.txtObjectives.setStartIcon(
            if (training) R.drawable.ic_pacer else R.drawable.ic_bag, color(R.color.loot), sizeDp = 22,
        )
    }

    private val gameLoop = object : Runnable {
        override fun run() {
            if (!gameRunning || isPaused) return

            val now = SystemClock.elapsedRealtime()
            val dtMs = now - lastTickAt
            lastTickAt = now
            elapsedMs += dtMs

            val game = engine
            val player = playerPosition()
            if (game != null && player != null) { // sans aucune position on attend, sans arrêter la boucle
                // dt plafonné : après un ralentissement, les zombies ne se « téléportent » pas
                val events = game.tick(player, playerSpeedKmh, minOf(dtMs, MAX_TICK_MS) / 1000.0, System.currentTimeMillis())
                proximityHaptics(game)
                // Écran éteint : on ne redessine rien, seuls le jeu et les vibrations continuent
                if (screenVisible) render(game, player)
                events.forEach { onGameEvent(game, it) }
            }

            if (gameRunning && !isPaused) handler.postDelayed(this, TICK_MS)
        }
    }

    private fun render(game: GameEngine, player: LatLon) {
        binding.txtTimer.text = Format.duration(elapsedMs)
        if (game.track.points.size != drawnTrailPoints) {
            drawnTrailPoints = game.track.points.size
            gameMap.updateTrail(game.track.points)
        }
        if (game.settings.mode == GameMode.TRAINING) {
            gameMap.setPacer(game.pacerPosition)
            updateHud()
        } else {
            gameMap.updateZombies(game.zombies)
            updateHunted(game.zombies.count { it.state == ZombieState.CHASING })
            updateActionButtons(game, player)
        }
        updateTargetHud(game, player)
        updateEffectsHud(game)
    }

    /** Flèche et distance vers l'objectif du moment : extraction ouverte, sinon le sac le plus proche. */
    private fun updateTargetHud(game: GameEngine, player: LatLon) {
        val exit = game.extraction?.takeIf { game.extractionUnlocked }
        val target = exit ?: game.remainingObjectives.minByOrNull { GeoMath.distanceMeters(player, it.position) }?.position
        binding.targetPill.isVisible = target != null
        if (target == null) return
        val distance = Format.distance(GeoMath.distanceMeters(player, target))
        binding.txtTarget.text = getString(
            when {
                exit != null -> R.string.target_exit
                game.settings.mode == GameMode.SURVIVAL -> R.string.target_supply
                else -> R.string.target_bag
            },
            distance,
        )
        val accent = color(if (exit != null) R.color.toxic else R.color.loot)
        binding.txtTarget.setTextColor(accent)
        binding.targetArrow.imageTintList = ColorStateList.valueOf(accent)
        // Direction par rapport au haut de l'écran (la carte peut tourner en vue 3D)
        val bearing = Math.toDegrees(GeoMath.bearingRad(player, target)) - gameMap.cameraBearing
        binding.targetArrow.rotation = bearing.toFloat()
    }

    private fun onGameEvent(game: GameEngine, event: GameEvent) {
        when (event) {
            is GameEvent.ObjectiveCollected -> {
                gameMap.setObjectives(game.remainingObjectives.map { it.position })
                vibrate(100)
                updateHud()
            }
            is GameEvent.ObjectiveSpawned -> {
                gameMap.setObjectives(game.remainingObjectives.map { it.position })
                showBanner(getString(R.string.banner_bag_spawned), R.color.loot)
            }
            is GameEvent.ItemFound -> {
                showBanner(getString(itemFoundText(event.item)), R.color.toxic)
                vibrate(150)
                updateHud()
            }
            is GameEvent.BonusSpotted -> {
                gameMap.setBonuses(game.bonuses.map { it.position })
                showBanner(getString(R.string.banner_bonus_spotted), R.color.bonus, subtitle = getString(R.string.banner_bonus_spotted_sub))
                vibratePattern(BONUS_PATTERN)
            }
            is GameEvent.BonusCollected, is GameEvent.BonusExpired -> gameMap.setBonuses(game.bonuses.map { it.position })
            GameEvent.ExtractionUnlocked -> {
                game.extraction?.let { gameMap.setExtraction(it, open = true) }
                vibrate(1000)
                showBanner(getString(R.string.toast_extraction_open), R.color.toxic)
            }
            is GameEvent.PlayerHit -> {
                updateHud()
                blinkLives()
                vibrate(500)
                showBanner(getString(R.string.toast_hit, event.livesLeft), R.color.blood)
            }
            is GameEvent.Scream -> {
                vibrate(700)
                showBanner(getString(R.string.banner_scream), R.color.zombie_screamer)
            }
            GameEvent.LureExpired -> {
                gameMap.setLure(null)
                showBanner(getString(R.string.banner_lure_over), R.color.ink_muted)
                updateHud()
            }
            GameEvent.GlueExpired -> {
                gameMap.setGlue(null)
                showBanner(getString(R.string.banner_glue_over), R.color.ink_muted)
                updateHud()
            }
            GameEvent.AdrenalineExpired -> {
                showBanner(getString(R.string.banner_adrenaline_over), R.color.ink_muted)
                updateHud()
                updateSpeedHud()
            }
            GameEvent.ShoveReady -> {
                vibrate(120)
                showBanner(getString(R.string.banner_shove_ready), R.color.toxic)
            }
            is GameEvent.WaveIncoming -> {
                vibrate(300)
                showBanner(getString(R.string.banner_wave, event.wave, event.count), R.color.blood)
            }
            is GameEvent.SupplyDropped -> {
                gameMap.setObjectives(game.remainingObjectives.map { it.position })
                showBanner(getString(R.string.banner_supply), R.color.loot)
            }
            GameEvent.PacerPassedYou -> {
                vibrate(600)
                showBanner(getString(R.string.banner_pacer_passed), R.color.blood)
            }
            GameEvent.YouPassedPacer -> {
                vibrate(150)
                showBanner(getString(R.string.banner_pacer_retaken), R.color.toxic)
            }
            GameEvent.Victory -> endGame(EndReason.VICTORY)
            GameEvent.Defeat -> endGame(EndReason.DEAD)
        }
    }

    /** Utilise un objet de l'inventaire là où se trouve le joueur. */
    private fun useItem(item: Item) {
        val game = engine ?: return
        val player = playerPosition() ?: return
        if (!game.useItem(item, player)) return
        vibrate(80)
        when (item) {
            Item.LURE -> {
                gameMap.setLure(game.lure?.position)
                showBanner(getString(R.string.banner_lure_placed), R.color.toxic)
            }
            Item.GLUE -> {
                gameMap.setGlue(game.glue?.position)
                showBanner(getString(R.string.banner_glue_placed), R.color.glue)
            }
            Item.ADRENALINE -> showBanner(getString(R.string.banner_adrenaline), R.color.toxic)
            Item.EXTRA_LIFE, Item.AMMO -> Unit
        }
        updateHud()
        updateSpeedHud()
        updateEffectsHud(game)
    }

    private fun shove() {
        val game = engine ?: return
        val player = playerPosition() ?: return
        val count = game.shove(player)
        if (count == 0) {
            showBanner(getString(R.string.banner_shove_empty), R.color.ink_muted)
            return
        }
        vibrate(250)
        showBanner(resources.getQuantityString(R.plurals.banner_shoved, count, count), R.color.toxic)
        gameMap.updateZombies(game.zombies)
        updateActionButtons(game, player)
    }

    private fun shoot() {
        val game = engine ?: return
        val player = playerPosition() ?: return
        game.shoot(player) ?: return
        vibrate(120)
        showBanner(getString(R.string.banner_shot), R.color.blood)
        gameMap.updateZombies(game.zombies)
        updateActionButtons(game, player)
    }

    private fun togglePause() {
        if (!gameRunning) return
        isPaused = !isPaused
        binding.pauseOverlay.isVisible = isPaused
        handler.removeCallbacks(gameLoop) // jamais deux boucles en parallèle
        if (isPaused) {
            binding.slideStop.reset()
            setNoiseVignette(false)
        } else {
            if (!pocketMode) pocketMode = GameService.start(this)
            lastTickAt = SystemClock.elapsedRealtime() // la durée de la pause ne compte pas
            updateSpeedHud()
            handler.post(gameLoop)
        }
    }

    private fun endGame(reason: EndReason) {
        val game = engine ?: return
        gameRunning = false
        isPaused = false
        handler.removeCallbacks(gameLoop)
        livesBlink?.cancel()
        setNoiseVignette(false)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        GameService.stop(this)
        pocketMode = false
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) locationManager.removeUpdates(this)

        val training = game.settings.mode == GameMode.TRAINING
        val record = GameRecord(
            timestampMs = System.currentTimeMillis(),
            // Mode lièvre : réussi si on finit devant lui
            victory = if (training) game.pacerGapMeters >= 0 && game.track.distanceMeters > 0 else reason == EndReason.VICTORY,
            durationMs = elapsedMs,
            distanceMeters = game.track.distanceMeters,
            bags = game.score,
            totalBags = game.objectiveTotal,
            difficulty = game.settings.difficulty,
            radiusMeters = game.settings.gameRadiusMeters.toInt(),
            mode = game.settings.mode,
            hits = game.hits,
            paceSecPerKm = if (training) game.settings.targetPaceSecPerKm else 0,
        )
        val badgesBefore = scoreRepository.loadBadges() + Achievements.unlocked(scoreBoard)
        val isNewRecord = scoreBoard.add(record)
        scoreRepository.save(scoreBoard)
        val badgesAfter = badgesBefore + Achievements.unlocked(scoreBoard)
        scoreRepository.saveBadges(badgesAfter)
        lastRecord = record
        lastRun = RunSummary(
            title = getString(R.string.health_session_title, modeLabel(record)),
            startMs = gameStartedAtMs,
            endMs = record.timestampMs,
            distanceMeters = record.distanceMeters,
            points = game.track.points.toList(),
            timesMs = game.track.times.toList(),
        )

        showResult(game, reason, record, isNewRecord, badgesAfter - badgesBefore)
    }

    // ------------------------------------------------------------------ Fin de partie

    private fun showResult(game: GameEngine, reason: EndReason, record: GameRecord, isNewRecord: Boolean, newBadges: Set<Badge>) {
        val (title, titleColor) = when {
            record.mode == GameMode.TRAINING ->
                if (record.victory) R.string.result_pacer_win to R.color.toxic else R.string.result_pacer_lose to R.color.loot
            reason == EndReason.VICTORY -> R.string.result_victory to R.color.toxic
            reason == EndReason.DEAD -> R.string.result_defeat to R.color.blood
            else -> R.string.result_abandon to R.color.ink_muted
        }
        binding.resultTitle.setText(title)
        binding.resultTitle.setTextColor(color(titleColor))
        binding.resultRecord.isVisible = isNewRecord
        binding.resultBadges.isVisible = newBadges.isNotEmpty()
        binding.resultBadges.text = getString(
            R.string.badge_unlocked,
            newBadges.joinToString(", ") { getString(badgeInfo(it).name) }.uppercase(Locale.getDefault()),
        )
        binding.resultTime.text = Format.duration(record.durationMs)
        binding.resultDistance.text = Format.distance(record.distanceMeters)

        // Troisième case : sacs, ou allure moyenne en mode lièvre
        val training = record.mode == GameMode.TRAINING
        binding.resultBagsIcon.setImageResource(if (training) R.drawable.ic_pacer else R.drawable.ic_bag)
        binding.resultBagsCaption.setText(if (training) R.string.caption_avg_pace else R.string.caption_bags)
        binding.resultBags.text = when (record.mode) {
            GameMode.TRAINING -> Format.averagePace(record.durationMs, record.distanceMeters) ?: "–"
            GameMode.SURVIVAL -> formatInt(record.bags)
            else -> getString(R.string.result_bags, record.bags, record.totalBags)
        }
        binding.resultSettings.text = when (record.mode) {
            GameMode.CLASSIC -> getString(R.string.result_settings, difficultyLabel(record.difficulty), record.radiusMeters)
            GameMode.SURVIVAL -> getString(R.string.result_settings_survival, difficultyLabel(record.difficulty))
            GameMode.DAILY -> getString(R.string.result_settings_daily, difficultyLabel(record.difficulty))
            GameMode.TRAINING -> getString(R.string.result_settings_training, Format.pace(record.paceSecPerKm))
        }

        binding.gameUIContainer.isVisible = false
        binding.btnRecenter.isVisible = false
        binding.pauseOverlay.isVisible = false
        binding.resultContainer.isVisible = true
        backCallback.isEnabled = true
        gameMap.clearEffects()

        // Carte : vue du dessus cadrée sur le parcours, au-dessus de la carte de résultat
        val track = game.track.points.toList()
        gameMap.updateTrail(track)
        binding.resultContainer.doOnLayout {
            gameMap.showResult(track, binding.resultCard.height + binding.resultButtons.height)
        }
    }

    private fun backToMenu() {
        binding.resultContainer.isVisible = false
        binding.menuContainer.isVisible = true
        backCallback.isEnabled = false
        gameMap.backToIdle()
        onMenuSettingsChanged()
    }

    // ------------------------------------------------------------------ HUD

    private fun updateHud() {
        val game = engine ?: return
        if (game.settings.mode == GameMode.TRAINING) {
            val gap = game.pacerGapMeters
            binding.txtObjectives.setTextColor(color(if (gap >= 0) R.color.toxic else R.color.blood))
            binding.txtObjectives.text =
                getString(if (gap >= 0) R.string.hud_gap_ahead else R.string.hud_gap_behind, Format.distance(abs(gap)))
        } else {
            binding.txtObjectives.setTextColor(color(R.color.ink))
            binding.txtObjectives.text = if (game.settings.mode == GameMode.SURVIVAL) formatInt(game.score)
            else getString(R.string.hud_objectives, game.score, game.objectiveTotal)
        }
        listOf(binding.heart1, binding.heart2, binding.heart3).forEachIndexed { index, heart ->
            heart.alpha = if (game.lives > index) 1f else 0.18f // cœur perdu : en filigrane
        }
        val lures = game.itemCount(Item.LURE)
        binding.btnLure.isVisible = lures > 0
        binding.btnLure.text = getString(R.string.item_count, lures)
        binding.btnLure.isEnabled = game.lure == null
        val shots = game.itemCount(Item.ADRENALINE)
        binding.btnAdrenaline.isVisible = shots > 0
        binding.btnAdrenaline.text = getString(R.string.item_count, shots)
        binding.btnAdrenaline.isEnabled = !game.isSilenced
        val glue = game.itemCount(Item.GLUE)
        binding.btnGlue.isVisible = glue > 0
        binding.btnGlue.text = getString(R.string.item_count, glue)
        binding.btnGlue.isEnabled = game.glue == null
        playerPosition()?.let { updateActionButtons(game, it) }
    }

    /** Poussée (énergie) et tir (actif seulement avec un zombie à portée), mis à jour à chaque image. */
    private fun updateActionButtons(game: GameEngine, player: LatLon) {
        val zombies = game.settings.mode.hasZombies
        binding.btnShove.isVisible = zombies
        if (zombies) {
            binding.btnShove.isEnabled = game.canShove
            binding.btnShove.text = if (game.canShove) getString(R.string.shove_ready)
            else getString(R.string.shove_charging, (game.energy * 100).toInt())
        }
        val ammo = game.itemCount(Item.AMMO)
        binding.btnShoot.isVisible = zombies && ammo > 0
        if (ammo > 0) {
            binding.btnShoot.text = getString(R.string.item_count, ammo)
            binding.btnShoot.isEnabled = game.shootTarget(player) != null
        }
    }

    /** Pastille des effets en cours, avec le temps restant. */
    private fun updateEffectsHud(game: GameEngine) {
        val parts = buildList {
            game.lure?.let { add(getString(R.string.effect_lure, ceil(it.remainingSeconds).toInt())) }
            game.glue?.let { add(getString(R.string.effect_glue, ceil(it.remainingSeconds).toInt())) }
            if (game.isSilenced) add(getString(R.string.effect_adrenaline, ceil(game.adrenalineSeconds).toInt()))
        }
        binding.txtEffects.isVisible = parts.isNotEmpty()
        if (parts.isNotEmpty()) binding.txtEffects.text = parts.joinToString(" · ")
    }

    /** Vitesse, état « silencieux / bruyant » et bords rouges quand le joueur fait du bruit. */
    private fun updateSpeedHud() {
        val game = engine
        binding.txtSpeed.text = getString(R.string.hud_speed, playerSpeedKmh)
        if (game != null && game.settings.mode == GameMode.TRAINING) {
            // Mode lièvre : pas de bruit, on rappelle l'allure visée
            binding.txtSpeed.setTextColor(color(R.color.ink))
            binding.txtNoise.apply {
                text = getString(R.string.hud_target_pace, Format.pace(game.settings.targetPaceSecPerKm))
                setTextColor(color(R.color.loot))
                backgroundTintList = ColorStateList.valueOf(color(R.color.loot_soft))
                setStartIcon(R.drawable.ic_pacer, color(R.color.loot))
            }
            setNoiseVignette(false)
            return
        }
        val silenced = game?.isSilenced == true && gameRunning
        val loud = playerSpeedKmh > Tuning.NOISE_THRESHOLD_KMH && !silenced
        val accent = color(if (loud) R.color.blood else R.color.toxic)
        binding.txtSpeed.setTextColor(if (loud) accent else color(R.color.ink))
        binding.txtNoise.apply {
            setText(
                when {
                    silenced -> R.string.hud_silenced
                    loud -> R.string.hud_loud
                    else -> R.string.hud_silent
                }
            )
            setTextColor(accent)
            backgroundTintList = ColorStateList.valueOf(color(if (loud) R.color.blood_soft else R.color.toxic_soft))
            setStartIcon(
                when {
                    silenced -> R.drawable.ic_syringe
                    loud -> R.drawable.ic_volume_up
                    else -> R.drawable.ic_volume_off
                },
                accent,
            )
        }
        setNoiseVignette(loud && gameRunning && !isPaused)
    }

    private fun setNoiseVignette(on: Boolean) {
        val vignette = binding.noiseVignette
        if (on) {
            if (noisePulse?.isRunning == true) return
            noisePulse = ObjectAnimator.ofFloat(vignette, View.ALPHA, 0.25f, 0.6f).apply {
                duration = NOISE_PULSE_MS
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        } else {
            noisePulse?.cancel()
            noisePulse = null
            vignette.animate().alpha(0f).setDuration(250).start()
        }
    }

    /** Pastille « X zombies te traquent » ; petite vibration quand la horde te repère. */
    private fun updateHunted(count: Int) {
        if (count > 0 && huntedCount == 0) vibrate(60)
        huntedCount = count
        binding.txtHunted.isVisible = count > 0
        if (count > 0) binding.txtHunted.text = resources.getQuantityString(R.plurals.hud_hunted, count, count)
    }

    /**
     * Vibrations de proximité (utiles téléphone en poche) : plus le zombie en chasse le plus proche
     * est près, plus les impulsions sont rapprochées et fortes. Mode lièvre : quand il te talonne.
     */
    private fun proximityHaptics(game: GameEngine) {
        val distance = if (game.settings.mode == GameMode.TRAINING) {
            game.pacerGapMeters.takeIf { it >= 0 } ?: return
        } else {
            game.nearestHunterMeters
        }
        if (distance > HAPTIC_RANGE_M) return
        val far = ((distance - HAPTIC_CLOSE_M) / (HAPTIC_RANGE_M - HAPTIC_CLOSE_M)).coerceIn(0.0, 1.0) // 0 = tout près
        val interval = (HAPTIC_MIN_INTERVAL_MS + far * (HAPTIC_MAX_INTERVAL_MS - HAPTIC_MIN_INTERVAL_MS)).toLong()
        val now = SystemClock.elapsedRealtime()
        if (now - lastPulseAt < interval) return
        lastPulseAt = now
        vibrate((40 + (1 - far) * 60).toLong(), amplitude = (255 - far * 175).toInt())
    }

    /** Annonce au centre du HUD (avec une ligne d'explication facultative), qui disparaît d'elle-même. */
    private fun showBanner(text: String, @ColorRes accent: Int, subtitle: String? = null) {
        val banner = binding.txtBanner
        handler.removeCallbacks(hideBanner)
        banner.animate().cancel()
        banner.text = SpannableStringBuilder(text).apply {
            if (subtitle != null) {
                append("\n")
                val from = length
                append(subtitle)
                setSpan(RelativeSizeSpan(0.6f), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(color(R.color.ink_muted)), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        banner.setTextColor(color(accent))
        banner.alpha = 0f
        banner.isVisible = true
        banner.animate().alpha(1f).setDuration(200).start()
        handler.postDelayed(hideBanner, BANNER_MS)
    }

    /** Les cœurs clignotent pendant l'invulnérabilité qui suit une morsure. */
    private fun blinkLives() {
        livesBlink?.cancel()
        val lives = binding.livesContainer
        livesBlink = ObjectAnimator.ofFloat(lives, View.ALPHA, 1f, 0.15f).apply {
            duration = BLINK_MS
            repeatMode = ValueAnimator.REVERSE
            repeatCount = (Tuning.INVULNERABILITY_S * 1000 / BLINK_MS).toInt() - 1
            doOnEnd { lives.alpha = 1f }
            start()
        }
    }

    // ------------------------------------------------------------------ Scores, rang et badges

    private fun updateMenuRecord() {
        val settings = readMenuSettings()
        binding.lblMenuRecord.isVisible = settings.mode != GameMode.TRAINING
        binding.lblMenuRecord.text = when (settings.mode) {
            GameMode.CLASSIC -> {
                val best = scoreBoard.best(settings.difficulty, settings.gameRadiusMeters.toInt(), settings.objectiveCount)
                if (best == null) getString(R.string.menu_no_record)
                else getString(R.string.menu_record, Format.duration(best.durationMs), Format.distance(best.distanceMeters))
            }
            GameMode.SURVIVAL -> {
                val best = scoreBoard.survivalBest(settings.difficulty)
                if (best == null) getString(R.string.menu_survival_no_record)
                else getString(R.string.menu_survival_record, Format.duration(best.durationMs), Format.distance(best.distanceMeters))
            }
            GameMode.DAILY -> {
                val best = scoreBoard.dailyBest(LocalDate.now())
                if (best == null) getString(R.string.menu_daily_no_record)
                else getString(R.string.menu_daily_record, Format.duration(best.durationMs), Format.distance(best.distanceMeters))
            }
            GameMode.TRAINING -> ""
        }
    }

    private fun updateRank() {
        val totalKm = scoreBoard.totalDistanceMeters / 1000
        binding.lblRank.text = getString(
            R.string.rank_line, getString(rankName(Progression.status(totalKm).rank)), Format.distance(scoreBoard.totalDistanceMeters),
        )
    }

    private fun weeklyGoalKm() = prefs.getInt(PREF_WEEKLY_GOAL, DEFAULT_WEEKLY_GOAL_KM)

    private fun updateWeekly() {
        val goal = weeklyGoalKm()
        val done = scoreBoard.weekDistanceMeters(LocalDate.now())
        binding.lblWeekly.text = if (done >= goal * 1000.0) getString(R.string.weekly_done, Format.distance(done))
        else getString(R.string.weekly_line, Format.distance(done), goal)
    }

    private fun showScoresSheet() {
        val sheet = SheetScoresBinding.inflate(layoutInflater)
        val board = scoreBoard

        // Rang
        val status = Progression.status(board.totalDistanceMeters / 1000)
        sheet.rankName.setText(rankName(status.rank))
        sheet.rankProgress.progress = (status.progress * 1000).roundToInt()
        sheet.rankNext.text = status.next?.let {
            getString(R.string.rank_next, Format.distance(status.kmToNext * 1000), getString(rankName(it)))
        } ?: getString(R.string.rank_top)

        // Objectif de la semaine (réglable ici)
        val weekDone = board.weekDistanceMeters(LocalDate.now())
        fun showWeekly(goal: Int) {
            sheet.weeklyGoal.text = getString(R.string.weekly_goal_value, goal)
            sheet.weeklyProgress.progress = (weekDone / (goal * 1000.0) * 1000).toInt().coerceAtMost(1000)
            sheet.weeklyText.text = getString(R.string.weekly_progress, Format.distance(weekDone), goal)
        }
        sheet.weeklySlider.restoreValue(weeklyGoalKm().toFloat())
        showWeekly(weeklyGoalKm())
        sheet.weeklySlider.addOnChangeListener { _, value, _ ->
            prefs.edit { putInt(PREF_WEEKLY_GOAL, value.toInt()) }
            showWeekly(value.toInt())
            updateWeekly()
        }

        sheet.statGames.text = formatInt(board.gamesPlayed)
        sheet.statWins.text = formatInt(board.victories)
        sheet.statDistance.text = Format.distance(board.totalDistanceMeters)

        // Badges (3 par ligne)
        val unlocked = scoreRepository.loadBadges() + Achievements.unlocked(board)
        sheet.badgesCount.text = getString(R.string.badges_count, unlocked.size, Badge.entries.size)
        Badge.entries.chunked(BADGES_PER_ROW).forEachIndexed { rowIndex, rowBadges ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                if (rowIndex > 0) setPadding(0, dp(8), 0, 0)
            }
            rowBadges.forEachIndexed { i, badge ->
                val tile = ItemBadgeBinding.inflate(layoutInflater, row, false)
                val info = badgeInfo(badge)
                val owned = badge in unlocked
                tile.icon.setImageResource(info.icon)
                tile.icon.imageTintList = ColorStateList.valueOf(color(if (owned) info.tint else R.color.ink_faint))
                tile.name.setText(info.name)
                tile.body.setText(info.body)
                tile.root.alpha = if (owned) 1f else 0.45f
                (tile.root.layoutParams as LinearLayout.LayoutParams).marginStart = if (i > 0) dp(8) else 0
                row.addView(tile.root)
            }
            sheet.badgesGrid.addView(row)
        }

        // Records classiques
        val bests = board.bests()
        if (bests.isEmpty()) {
            addScoreRow(sheet.recordsList, R.drawable.ic_trophy, R.color.ink_faint, getString(R.string.scores_no_record))
        }
        for (r in bests) {
            addScoreRow(
                sheet.recordsList, R.drawable.ic_trophy, R.color.loot,
                title = getString(R.string.scores_record_title, difficultyLabel(r.difficulty), r.radiusMeters),
                subtitle = getString(R.string.scores_record_subtitle, r.totalBags, Format.distance(r.distanceMeters)),
                value = Format.duration(r.durationMs),
            )
        }

        // Survie
        val survival = board.survivalBests()
        sheet.survivalCaption.isVisible = survival.isNotEmpty()
        for (r in survival) {
            addScoreRow(
                sheet.survivalList, R.drawable.ic_skull, R.color.blood,
                title = getString(R.string.scores_survival_title, difficultyLabel(r.difficulty)),
                subtitle = getString(R.string.scores_survival_subtitle, Format.distance(r.distanceMeters)),
                value = Format.duration(r.durationMs),
            )
        }

        // Défi du jour
        val today = LocalDate.now()
        val dailyBest = board.dailyBest(today)
        val streak = board.dailyStreak(today)
        addScoreRow(
            sheet.dailyList, R.drawable.ic_calendar, R.color.loot,
            title = dailyBest?.let { getString(R.string.menu_daily_record, Format.duration(it.durationMs), Format.distance(it.distanceMeters)) }
                ?: getString(R.string.menu_daily_no_record),
            subtitle = if (streak > 0) resources.getQuantityString(R.plurals.daily_streak, streak, streak) else getString(R.string.daily_no_streak),
        )

        // Dernières parties
        val recent = board.recent(RECENT_GAMES_SHOWN)
        if (recent.isEmpty()) {
            addScoreRow(sheet.recentList, R.drawable.ic_run, R.color.ink_faint, getString(R.string.scores_empty))
        }
        val dateFormat = SimpleDateFormat("dd/MM · HH:mm", Locale.getDefault())
        for (r in recent) {
            addScoreRow(
                sheet.recentList,
                icon = when {
                    r.mode == GameMode.TRAINING -> R.drawable.ic_pacer
                    r.victory -> R.drawable.ic_flag
                    else -> R.drawable.ic_skull
                },
                tint = when {
                    r.mode == GameMode.TRAINING -> if (r.victory) R.color.toxic else R.color.loot
                    r.victory -> R.color.toxic
                    else -> R.color.blood
                },
                title = dateFormat.format(Date(r.timestampMs)),
                subtitle = recentSubtitle(r),
                value = Format.duration(r.durationMs),
            )
        }
        showSheet(sheet.root)
    }

    private fun recentSubtitle(r: GameRecord): String = when (r.mode) {
        // En survie les ravitaillements tombent sans fin : seul le nombre ramassé compte
        GameMode.SURVIVAL -> resources.getQuantityString(
            R.plurals.scores_recent_survival, r.bags, modeLabel(r), r.bags, Format.distance(r.distanceMeters),
        )
        GameMode.TRAINING -> getString(R.string.scores_recent_training, Format.pace(r.paceSecPerKm), Format.distance(r.distanceMeters))
        else -> getString(
            R.string.scores_recent_subtitle,
            modeLabel(r), formatRadius(r.radiusMeters),
            r.bags, r.totalBags, Format.distance(r.distanceMeters),
        )
    }

    private fun addScoreRow(
        container: LinearLayout,
        @DrawableRes icon: Int,
        @ColorRes tint: Int,
        title: String,
        subtitle: String? = null,
        value: String? = null,
    ) {
        val row = ItemScoreBinding.inflate(layoutInflater, container, true)
        row.icon.setImageResource(icon)
        row.icon.imageTintList = ColorStateList.valueOf(color(tint))
        row.title.text = title
        row.subtitle.isVisible = subtitle != null
        row.subtitle.text = subtitle
        row.value.isVisible = value != null
        row.value.text = value
    }

    private fun showRulesSheet() = showSheet(SheetRulesBinding.inflate(layoutInflater).root)

    private fun showSheet(content: View) {
        BottomSheetDialog(this).apply {
            setContentView(content)
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
            show()
        }
    }

    private class BadgeInfo(
        @param:StringRes val name: Int,
        @param:StringRes val body: Int,
        @param:DrawableRes val icon: Int,
        @param:ColorRes val tint: Int,
    )

    private fun badgeInfo(badge: Badge) = when (badge) {
        Badge.FIRST_RUN -> BadgeInfo(R.string.badge_first_run, R.string.badge_first_run_body, R.drawable.ic_run, R.color.toxic)
        Badge.FIRST_WIN -> BadgeInfo(R.string.badge_first_win, R.string.badge_first_win_body, R.drawable.ic_flag, R.color.toxic)
        Badge.ESCAPE_5K -> BadgeInfo(R.string.badge_escape, R.string.badge_escape_body, R.drawable.ic_flag, R.color.loot)
        Badge.TEN_K -> BadgeInfo(R.string.badge_ten_k, R.string.badge_ten_k_body, R.drawable.ic_run, R.color.loot)
        Badge.MARATHON -> BadgeInfo(R.string.badge_marathon, R.string.badge_marathon_body, R.drawable.ic_trophy, R.color.loot)
        Badge.BAGS_50 -> BadgeInfo(R.string.badge_bags, R.string.badge_bags_body, R.drawable.ic_bag, R.color.loot)
        Badge.HARD_WIN -> BadgeInfo(R.string.badge_hard_win, R.string.badge_hard_win_body, R.drawable.ic_bolt, R.color.blood)
        Badge.FLAWLESS -> BadgeInfo(R.string.badge_flawless, R.string.badge_flawless_body, R.drawable.ic_heart, R.color.blood)
        Badge.CLOSE_CALL -> BadgeInfo(R.string.badge_close_call, R.string.badge_close_call_body, R.drawable.ic_heart_plus, R.color.blood)
        Badge.SURVIVOR_10 -> BadgeInfo(R.string.badge_survivor, R.string.badge_survivor_body, R.drawable.ic_skull, R.color.zombie_screamer)
        Badge.DAILY_STREAK_3 -> BadgeInfo(R.string.badge_streak, R.string.badge_streak_body, R.drawable.ic_calendar, R.color.toxic)
        Badge.PACER_BEATEN -> BadgeInfo(R.string.badge_pacer, R.string.badge_pacer_body, R.drawable.ic_pacer, R.color.loot)
    }

    @StringRes
    private fun rankName(rank: Rank) = when (rank) {
        Rank.PREY -> R.string.rank_prey
        Rank.RUNNER -> R.string.rank_runner
        Rank.SURVIVOR -> R.string.rank_survivor
        Rank.VETERAN -> R.string.rank_veteran
        Rank.LEGEND -> R.string.rank_legend
        Rank.IMMORTAL -> R.string.rank_immortal
    }

    @StringRes
    private fun itemFoundText(item: Item) = when (item) {
        Item.LURE -> R.string.item_found_lure
        Item.ADRENALINE -> R.string.item_found_adrenaline
        Item.EXTRA_LIFE -> R.string.item_found_life
        Item.AMMO -> R.string.item_found_ammo
        Item.GLUE -> R.string.item_found_glue
    }

    private fun difficultyLabel(difficulty: Difficulty) = getString(
        when (difficulty) {
            Difficulty.EASY -> R.string.difficulty_easy
            Difficulty.NORMAL -> R.string.difficulty_normal
            Difficulty.HARD -> R.string.difficulty_hard
        }
    )

    /** « Moyens », « Survie · Moyens », « Défi · Moyens » ou « Lièvre · 6:00 ». */
    private fun modeLabel(record: GameRecord) = when (record.mode) {
        GameMode.CLASSIC -> difficultyLabel(record.difficulty)
        GameMode.SURVIVAL -> getString(R.string.mode_survival) + " · " + difficultyLabel(record.difficulty)
        GameMode.DAILY -> getString(R.string.mode_daily) + " · " + difficultyLabel(record.difficulty)
        GameMode.TRAINING -> getString(R.string.mode_training) + " · " + Format.pace(record.paceSecPerKm)
    }

    // ------------------------------------------------------------------ Partage et export

    /** Image = capture de la carte (cadrée sur le tracé) + carte de résultat, sans les boutons. */
    private fun shareGameResult() {
        val record = lastRecord ?: return
        gameMap.snapshot { mapBitmap ->
            if (mapBitmap == null || isDestroyed) {
                toast(R.string.toast_share_failed)
                return@snapshot
            }
            shareImage(composeShareImage(mapBitmap), shareText(record))
        }
    }

    private fun composeShareImage(mapBitmap: Bitmap): Bitmap {
        val map = binding.map
        val card = binding.resultCard
        val mapPos = IntArray(2).also { map.getLocationInWindow(it) }
        val cardPos = IntArray(2).also { card.getLocationInWindow(it) }
        val cardLeft = (cardPos[0] - mapPos[0]).toFloat()
        val cardTop = (cardPos[1] - mapPos[1]).toFloat()
        val height = (cardTop.toInt() + card.height).coerceIn(1, map.height)

        val image = createBitmap(map.width, height)
        val canvas = Canvas(image)
        canvas.drawBitmap(mapBitmap, null, android.graphics.Rect(0, 0, map.width, map.height), null)
        canvas.withTranslation(cardLeft, cardTop) { card.draw(this) }
        return image
    }

    private fun shareText(record: GameRecord) = when {
        record.mode == GameMode.TRAINING -> getString(
            R.string.share_text_training, Format.distance(record.distanceMeters), Format.duration(record.durationMs),
            Format.averagePace(record.durationMs, record.distanceMeters) ?: "–",
        )
        record.victory -> getString(
            R.string.share_text_victory, record.bags, Format.distance(record.distanceMeters), Format.duration(record.durationMs),
        )
        else -> getString(R.string.share_text_defeat, Format.duration(record.durationMs), Format.distance(record.distanceMeters))
    }

    private fun shareImage(image: Bitmap, text: String) {
        try {
            val dir = File(cacheDir, "images").apply { mkdirs() }
            val file = File(dir, "zombie_run.png")
            FileOutputStream(file).use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val uri = FileProvider.getUriForFile(this, "$packageName.provider", file)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, text)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(share, getString(R.string.share_chooser)))
        } catch (e: Exception) {
            toast(R.string.toast_share_failed)
        } finally {
            image.recycle()
        }
    }

    /**
     * Fichier GPX du parcours, enregistré où le joueur veut (Téléchargements, Drive…) via le
     * sélecteur de fichiers d'Android, puis importable sur Strava, Garmin Connect, etc.
     */
    private fun exportGpx() {
        val run = lastRun ?: return
        if (run.points.size < 2) {
            toast(R.string.toast_gpx_empty)
            return
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date(run.startMs))
        try {
            gpxFileRequest.launch("runningmap-$stamp.gpx")
        } catch (e: ActivityNotFoundException) {
            toast(R.string.toast_export_failed)
        }
    }

    private fun writeGpx(uri: Uri) {
        val run = lastRun ?: return
        try {
            val gpx = Gpx.write(run.title, run.points, run.timesMs)
            contentResolver.openOutputStream(uri)?.use { it.write(gpx.toByteArray(Charsets.UTF_8)) }
                ?: throw java.io.IOException("Flux indisponible")
            toast(R.string.toast_gpx_saved, long = true)
        } catch (e: Exception) {
            toast(R.string.toast_export_failed)
        }
    }

    // ------------------------------------------------------------------ Utilitaires

    @ColorInt
    private fun color(@ColorRes res: Int) = ContextCompat.getColor(this, res)

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private fun formatInt(value: Int): String = NumberFormat.getIntegerInstance().format(value)

    private fun formatRadius(meters: Int): String =
        if (meters < 1000) getString(R.string.radius_meters, meters) else getString(R.string.radius_km, meters / 1000.0)

    /** Petite icône colorée devant le texte d'une pastille. */
    private fun TextView.setStartIcon(@DrawableRes res: Int, @ColorInt tint: Int, sizeDp: Int = 16) {
        val px = (sizeDp * resources.displayMetrics.density).toInt()
        val icon = AppCompatResources.getDrawable(context, res)!!.mutate().apply {
            setBounds(0, 0, px, px)
            setTint(tint)
        }
        setCompoundDrawablesRelative(icon, null, null, null)
    }

    private fun obtainVibrator(): Vibrator =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(VIBRATOR_SERVICE) as Vibrator
        }

    private fun vibrate(durationMs: Long, amplitude: Int = VibrationEffect.DEFAULT_AMPLITUDE) {
        if (!vibrator.hasVibrator()) return
        val level = if (vibrator.hasAmplitudeControl() && amplitude != VibrationEffect.DEFAULT_AMPLITUDE) {
            amplitude.coerceIn(1, 255)
        } else {
            VibrationEffect.DEFAULT_AMPLITUDE
        }
        vibrator.vibrate(VibrationEffect.createOneShot(durationMs, level))
    }

    private fun vibratePattern(timings: LongArray) {
        if (vibrator.hasVibrator()) vibrator.vibrate(VibrationEffect.createWaveform(timings, -1))
    }

    private fun toast(@StringRes text: Int, long: Boolean = false) {
        Toast.makeText(this, getString(text), if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val TICK_MS = 100L
        const val MAX_TICK_MS = 500L
        const val BLINK_MS = 250L
        const val NOISE_PULSE_MS = 650L
        const val BANNER_MS = 2_800L
        const val RECENT_GAMES_SHOWN = 10
        const val BADGES_PER_ROW = 3
        const val PREF_VIEW_3D = "view3d"
        const val PREF_MODE = "mode"
        const val PREF_DIFFICULTY = "difficulty"
        const val PREF_RADIUS = "radius"
        const val PREF_BAGS = "bags"
        const val PREF_PACE = "pace"
        const val PREF_WEEKLY_GOAL = "weekly_goal_km"
        const val PREF_NOTIF_ASKED = "notif_asked"
        const val DEFAULT_WEEKLY_GOAL_KM = 10
        /** Une position plus vieille n'est pas utilisée pour démarrer une partie. */
        const val FRESH_LOCATION_MS = 60_000L
        /** Après un fix GPS, les positions réseau (moins précises) sont ignorées pendant ce temps. */
        const val GPS_PRIORITY_MS = 10_000L
        /** Nouveau préchargement du plan des rues si le joueur s'est déplacé d'autant. */
        const val PREFETCH_MOVE_M = 1_000.0
        // Carte hors ligne : la zone de jeu + une marge (tuiles vectorielles très légères)
        const val OFFLINE_MAP_MARGIN_M = 600.0
        const val OFFLINE_MAP_MIN_RADIUS_M = 2_000.0
        const val OFFLINE_MAP_MAX_RADIUS_M = 6_000.0
        // Vibrations de proximité : de 120 m (une impulsion légère toutes les 2,5 s) à 10 m (fortes, rapprochées)
        const val HAPTIC_RANGE_M = 120.0
        const val HAPTIC_CLOSE_M = 10.0
        const val HAPTIC_MIN_INTERVAL_MS = 350.0
        const val HAPTIC_MAX_INTERVAL_MS = 2_500.0
        /** Cache bonus repérée : deux petites impulsions. */
        val BONUS_PATTERN = longArrayOf(0, 70, 90, 70)
    }
}
