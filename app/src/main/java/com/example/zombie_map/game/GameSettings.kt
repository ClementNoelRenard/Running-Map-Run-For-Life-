package com.example.zombie_map.game

/** Vitesse de poursuite des zombies selon la difficulté choisie dans le menu. */
enum class Difficulty(val chaseSpeedKmh: Double) {
    EASY(4.0),    // « Lents »
    NORMAL(10.0), // « Moyens »
    HARD(22.0),   // « Enragés »
}

enum class GameMode {
    /** Ramasser tous les sacs puis rejoindre l'extraction. */
    CLASSIC,
    /** Pas d'extraction : tenir le plus longtemps possible, la horde grossit chaque minute. */
    SURVIVAL,
    /** Partie classique imposée, la même pour tout le monde un jour donné. */
    DAILY,
}

/** Les différentes sortes de zombies (proportions : [spawnWeight] sur 100). */
enum class ZombieType(val speedMultiplier: Double, val spawnWeight: Int) {
    /** Le zombie ordinaire. */
    WALKER(1.0, 76),
    /** Rare et rapide. */
    RUNNER(1.8, 8),
    /** Quand il te repère, il hurle et alerte toute la horde autour de lui. */
    SCREAMER(1.0, 6),
    /** Lent, mais ne lâche jamais ta piste. */
    STALKER(0.6, 10),
}

/** Objets trouvés dans les sacs. */
enum class Item {
    /** Posé au sol, attire la horde proche pendant 30 s. */
    LURE,
    /** Pendant 30 s, le joueur reste silencieux même en courant. */
    ADRENALINE,
    /** Une vie de plus (dans la limite de 3). */
    EXTRA_LIFE,
}

/** Réglages choisis par le joueur dans le menu. */
data class GameSettings(
    val difficulty: Difficulty = Difficulty.EASY,
    val gameRadiusMeters: Double = 500.0,
    val objectiveCount: Int = 5,
    val mode: GameMode = GameMode.CLASSIC,
)

/** Équilibrage du jeu. Distances en mètres, vitesses en km/h, durées en secondes. */
object Tuning {
    const val START_LIVES = 3

    /** Au-dessus de cette vitesse, le joueur fait du bruit et s'entend de loin. */
    const val NOISE_THRESHOLD_KMH = 5.0

    // --- Détection ---
    /** Un zombie voit le joueur à cette distance, même s'il est silencieux. */
    const val VISUAL_RADIUS_M = 20.0
    /** Un zombie entend un joueur bruyant à cette distance. */
    const val HEARING_RADIUS_M = 200.0
    /** Au-delà, un zombie abandonne la poursuite (sauf traqueur ou zombie alerté). */
    const val LOSE_TRACK_RADIUS_M = 300.0
    /** Un zombie en chasse entraîne les zombies errants à cette distance (effet de meute). */
    const val PACK_RADIUS_M = 100.0
    /** Portée du hurlement d'un hurleur. */
    const val SCREAM_RADIUS_M = 350.0
    /** Un zombie alerté par un hurlement ne lâche pas la piste pendant ce temps. */
    const val ALERT_S = 30.0

    // --- Contacts ---
    const val HIT_RADIUS_M = 5.0
    /** Après une morsure, le zombie est repoussé de cette distance. */
    const val HIT_PUSHBACK_M = 30.0
    /** Après une morsure, le joueur est invulnérable (les zombies sont juste repoussés). */
    const val INVULNERABILITY_S = 3.0
    /** Rayon de ramassage d'un sac = rayon du halo affiché. */
    const val OBJECTIVE_RADIUS_M = 20.0
    /** Rayon de l'extraction = rayon du halo affiché. */
    const val EXTRACTION_RADIUS_M = 30.0
    /** L'extraction est placée entre 80 % et 100 % du rayon de la zone. */
    const val EXTRACTION_MIN_RATIO = 0.8

    // --- Objets ---
    /** Chance qu'un sac contienne un objet (toujours en mode survie). */
    const val ITEM_CHANCE = 0.5
    const val LURE_DURATION_S = 30.0
    /** Les zombies à cette distance du leurre se détournent du joueur. */
    const val LURE_RADIUS_M = 400.0
    /** Arrivé à cette distance du leurre, un zombie l'attend. */
    const val LURE_REACHED_M = 6.0
    const val ADRENALINE_DURATION_S = 30.0

    // --- Zombies ---
    const val WANDER_SPEED_KMH = 3.2
    /** Un zombie errant reste autour de son point d'apparition. */
    const val WANDER_RADIUS_M = 300.0
    /** Chaque zombie a sa propre vitesse : ×0,8 à ×1,3 la vitesse de la difficulté. */
    const val SPEED_FACTOR_MIN = 0.8
    const val SPEED_FACTOR_MAX = 1.3
    /** Densité de la horde (≈ celle des 20 000 zombies sur 20 km de la version d'origine). */
    const val ZOMBIE_DENSITY_PER_KM2 = 24.0
    /**
     * Les zombies apparaissent jusqu'à cette distance au-delà de la zone de jeu. Au-delà, ils ne
     * pourraient jamais rattraper le joueur (abandon de la chasse à 300 m, meute à 100 m).
     */
    const val ZOMBIE_SPAWN_MARGIN_M = 500.0
    /** Aucun zombie ni sac n'apparaît aussi près du joueur au départ. */
    const val SAFE_START_RADIUS_M = 50.0
    /** Plafond de la horde (performances), atteint seulement après une longue survie. */
    const val MAX_ZOMBIES = 4_000

    // --- Mode survie ---
    const val SURVIVAL_WAVE_INTERVAL_S = 60.0
    /** Vague n (à partir de 0) : BASE + n × GROWTH zombies. */
    const val SURVIVAL_WAVE_BASE = 6
    const val SURVIVAL_WAVE_GROWTH = 3
    const val SURVIVAL_WAVE_MIN_M = 250.0
    const val SURVIVAL_WAVE_MAX_M = 500.0
    const val SURVIVAL_SUPPLY_INTERVAL_S = 90.0
    const val SURVIVAL_SUPPLY_MIN_M = 120.0
    const val SURVIVAL_SUPPLY_MAX_M = 400.0
    /** Ravitaillements présents dès le départ. */
    const val SURVIVAL_START_SUPPLIES = 2

    // --- Tracé ---
    /** Pas minimal entre deux points du tracé : filtre le bruit du GPS à l'arrêt. */
    const val TRACK_MIN_STEP_M = 5.0

    // --- Plan des rues ---
    /** En dessous de cette distance, un zombie en chasse quitte la rue et fonce sur sa cible. */
    const val DIRECT_CHASE_M = 25.0
    /** Portée (par les rues) du calcul de plus court chemin vers la cible. */
    const val FLOW_MAX_DISTANCE_M = 1_500.0
    /** Rayon téléchargé : au moins 2 km pour rejouer hors ligne autour du même endroit… */
    const val ROAD_DOWNLOAD_MIN_RADIUS_M = 2_000.0
    /** … et au plus 3 km pour que le téléchargement reste raisonnable en ville. */
    const val ROAD_DOWNLOAD_MAX_RADIUS_M = 3_000.0
    /** Marge du plan des rues au-delà de la zone d'apparition des zombies. */
    const val ROAD_EXTRA_MARGIN_M = 100.0
}
