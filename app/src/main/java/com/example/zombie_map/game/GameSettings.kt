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
    /** Entraînement sans zombies : un « lièvre » court à l'allure visée sur ton propre parcours. */
    TRAINING;

    /** Modes avec une horde de zombies. */
    val hasZombies: Boolean get() = this != TRAINING
    /** Modes « sacs puis extraction ». */
    val hasExtraction: Boolean get() = this == CLASSIC || this == DAILY
}

/**
 * Moment de la partie, d'après l'heure locale au lancement. Le jour est la référence ;
 * la nuit, la horde est moins nombreuse et un peu plus lente, mais elle te piste bien plus longtemps.
 */
enum class Period(val zombieCountFactor: Double, val chaseSpeedFactor: Double, val loseTrackFactor: Double) {
    DAY(1.0, 1.0, 1.0),
    NIGHT(0.65, 0.9, 1.6);

    companion object {
        const val NIGHT_START_HOUR = 21
        const val NIGHT_END_HOUR = 6

        fun atHour(hour: Int): Period = if (hour >= NIGHT_START_HOUR || hour < NIGHT_END_HOUR) NIGHT else DAY
    }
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

/** Objets trouvés dans les sacs et les caches bonus. */
enum class Item {
    /** Posé au sol, attire la horde proche pendant 30 s. */
    LURE,
    /** Pendant 30 s, le joueur reste silencieux même en courant. */
    ADRENALINE,
    /** Une vie de plus (dans la limite de 3). */
    EXTRA_LIFE,
    /** Cartouches pour abattre un zombie tout proche. */
    AMMO,
    /** Flaque de glu posée au sol : les zombies qui y entrent avancent au ralenti. */
    GLUE,
}

/** Réglages choisis par le joueur dans le menu. */
data class GameSettings(
    val difficulty: Difficulty = Difficulty.EASY,
    val gameRadiusMeters: Double = 500.0,
    val objectiveCount: Int = 5,
    val mode: GameMode = GameMode.CLASSIC,
    val period: Period = Period.DAY,
    /** Mode lièvre : allure visée, en secondes par kilomètre. */
    val targetPaceSecPerKm: Int = Tuning.PACE_DEFAULT_S,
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

    // --- Apparition des sacs (un à la fois, sur une rue que le joueur peut rejoindre) ---
    /** Distance (par les rues) du prochain sac : entre 25 % et 60 % du rayon de la zone… */
    const val BAG_MIN_RATIO = 0.25
    const val BAG_MAX_RATIO = 0.6
    /** … bornée pour rester jouable dans les petites comme dans les grandes zones. */
    const val BAG_MIN_FLOOR_M = 100.0
    const val BAG_MIN_CAP_M = 500.0
    const val BAG_MAX_FLOOR_M = 250.0
    const val BAG_MAX_CAP_M = 1_200.0

    // --- Caches bonus (découvertes en courant) ---
    /** Une cache apparaît tous les 250 à 450 m parcourus… */
    const val BONUS_EVERY_MIN_M = 250.0
    const val BONUS_EVERY_MAX_M = 450.0
    /** … à 60–160 m (par les rues), de préférence devant le joueur… */
    const val BONUS_MIN_M = 60.0
    const val BONUS_MAX_M = 160.0
    /** … et disparaît si elle n'est pas ramassée à temps. */
    const val BONUS_LIFETIME_S = 120.0
    const val MAX_BONUSES = 2
    /** « Devant » = à moins de 70° de la direction de course. */
    const val BONUS_AHEAD_DEG = 70.0
    /** Direction de course mesurée sur les derniers mètres du parcours. */
    const val HEADING_SAMPLE_M = 30.0

    // --- Objets ---
    /** Chance qu'un sac contienne un objet (toujours pour un ravitaillement ou une cache). */
    const val ITEM_CHANCE = 0.35
    const val LURE_DURATION_S = 30.0
    /** Les zombies à cette distance du leurre se détournent du joueur. */
    const val LURE_RADIUS_M = 400.0
    /** Arrivé à cette distance du leurre, un zombie l'attend. */
    const val LURE_REACHED_M = 6.0
    const val ADRENALINE_DURATION_S = 30.0
    /** Cartouches par boîte de munitions. */
    const val AMMO_PER_PICKUP = 3
    /** Un zombie ne peut être abattu qu'à cette distance. */
    const val SHOOT_RANGE_M = 30.0
    const val GLUE_RADIUS_M = 35.0
    const val GLUE_DURATION_S = 45.0
    /** Dans la glu, un zombie n'avance qu'à 30 % de sa vitesse. */
    const val GLUE_SPEED_FACTOR = 0.3

    // --- Énergie et poussée ---
    /** L'énergie se recharge en courant : pleine tous les 300 m. */
    const val SHOVE_CHARGE_M = 300.0
    /** La poussée repousse les zombies à cette distance… */
    const val SHOVE_RADIUS_M = 60.0
    /** … de tant de mètres, et les sonne un moment. */
    const val SHOVE_DISTANCE_M = 45.0
    const val SHOVE_STUN_S = 4.0

    // --- Mode lièvre ---
    /** Le lièvre part après toi : ton avance au départ. */
    const val PACER_HEAD_START_S = 15.0
    const val PACE_MIN_S = 240 // 4:00 /km
    const val PACE_MAX_S = 540 // 9:00 /km
    const val PACE_STEP_S = 15
    const val PACE_DEFAULT_S = 360 // 6:00 /km

    // --- Quartier animé, grosse horde ---
    /** Densité de rues de référence (points de rue au km²) ; au-dessus, la horde grossit. */
    const val ROAD_DENSITY_REFERENCE_PER_KM2 = 600.0
    const val ROAD_DENSITY_FACTOR_MIN = 0.6
    const val ROAD_DENSITY_FACTOR_MAX = 1.5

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
