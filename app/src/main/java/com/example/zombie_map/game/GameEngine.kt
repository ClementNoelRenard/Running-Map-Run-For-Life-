package com.example.zombie_map.game

import java.util.EnumMap
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.random.Random

enum class ZombieState {
    WANDERING,
    /** Poursuit le joueur. */
    CHASING,
    /** Attiré par un leurre. */
    LURED,
}

class Zombie(
    var position: LatLon,
    val home: LatLon,
    val speedFactor: Double,
    val type: ZombieType = ZombieType.WALKER,
) {
    var state = ZombieState.WANDERING

    /** Un hurleur ne hurle qu'une fois. */
    var hasScreamed = false
    /** Alerté par un hurlement : ne lâche pas la piste pendant ce temps (s). */
    var alertSeconds = 0.0
    /** Sonné par une poussée : ne bouge plus et ne mord pas pendant ce temps (s). */
    var stunSeconds = 0.0

    // Mode ligne droite
    var wanderTarget: LatLon? = null

    // Mode rues (indices de nœuds du RoadGraph, -1 = aucun)
    /** Dernier point de rue atteint (-1 = hors du réseau). */
    var node = -1
    var previousNode = -1
    /** Point de rue vers lequel le zombie marche. */
    var targetNode = -1
    /** Le zombie fonce en ligne droite tant que sa cible reste près de ce point de rue. */
    var rushRoot = -1

    fun leaveRoad() {
        node = -1
        previousNode = -1
        targetNode = -1
    }
}

class Objective(val position: LatLon)

/** Cache bonus apparue près du joueur : un objet à ramasser avant qu'elle disparaisse. */
class Bonus(val position: LatLon, val item: Item) {
    var remainingSeconds = Tuning.BONUS_LIFETIME_S
        internal set
}

/** Leurre posé par le joueur. */
class Lure(val position: LatLon) {
    var remainingSeconds = Tuning.LURE_DURATION_S
        internal set
}

/** Flaque de glu posée par le joueur. */
class GlueTrap(val position: LatLon) {
    var remainingSeconds = Tuning.GLUE_DURATION_S
        internal set
}

/** Ce qui s'est passé pendant un [GameEngine.tick], pour que l'écran réagisse (HUD, vibration…). */
sealed interface GameEvent {
    data class ObjectiveCollected(val objective: Objective) : GameEvent
    /** Un nouveau sac est apparu (les sacs apparaissent un par un). */
    data class ObjectiveSpawned(val objective: Objective) : GameEvent
    data class ItemFound(val item: Item) : GameEvent
    data class BonusSpotted(val bonus: Bonus) : GameEvent
    data class BonusCollected(val bonus: Bonus) : GameEvent
    data class BonusExpired(val bonus: Bonus) : GameEvent
    data object ExtractionUnlocked : GameEvent
    data class PlayerHit(val livesLeft: Int) : GameEvent
    data class Scream(val position: LatLon) : GameEvent
    data object LureExpired : GameEvent
    data object AdrenalineExpired : GameEvent
    data object GlueExpired : GameEvent
    /** L'énergie est pleine : la poussée est prête. */
    data object ShoveReady : GameEvent
    data class WaveIncoming(val wave: Int, val count: Int) : GameEvent
    data class SupplyDropped(val objective: Objective) : GameEvent
    /** Mode lièvre : le lièvre vient de te dépasser… */
    data object PacerPassedYou : GameEvent
    /** … ou tu viens de le redoubler. */
    data object YouPassedPacer : GameEvent
    data object Victory : GameEvent
    data object Defeat : GameEvent
}

/**
 * Règles d'une partie, sans aucune dépendance Android : l'écran appelle [tick] à intervalle
 * régulier avec la position et la vitesse du joueur, puis affiche l'état et réagit aux événements.
 */
class GameEngine(
    val settings: GameSettings,
    zombies: List<Zombie>,
    objectives: List<Objective>,
    /** Point d'extraction s'il est déjà connu ; sinon il apparaît quand tous les sacs sont ramassés. */
    extraction: LatLon?,
    private val random: Random = Random.Default,
    private val navigator: ZombieNavigator = StraightNavigator(random),
    private val spawner: Spawner = Spawner(null, random),
    /** Nombre de sacs à ramasser (les suivants apparaissent un par un près du joueur). */
    val objectiveTotal: Int = objectives.size,
    /** Centre de la zone de jeu (point de départ) ; à défaut, la première position du joueur. */
    zoneCenter: LatLon? = null,
    /** Caches bonus qui apparaissent en courant. */
    private val spawnBonuses: Boolean = false,
) {
    private val horde = ArrayList(zombies)
    val zombies: List<Zombie> get() = horde

    private val remaining = objectives.toMutableList()
    val remainingObjectives: List<Objective> get() = remaining

    var extraction: LatLon? = extraction
        private set

    private var zoneCenter: LatLon? = zoneCenter

    /** true si les zombies suivent les rues (plan chargé), false s'ils vont en ligne droite. */
    val followsRoads: Boolean get() = navigator.followsRoads

    var score = 0
        private set
    var lives = Tuning.START_LIVES
        private set
    /** Morsures subies (badges « Intouchable » et « Sueurs froides »). */
    var hits = 0
        private set
    var extractionUnlocked = false
        private set
    var isOver = false
        private set
    var elapsedSeconds = 0.0
        private set

    /** Temps d'invulnérabilité restant après une morsure (secondes). */
    var invulnerableSeconds = 0.0
        private set
    val isInvulnerable get() = invulnerableSeconds > 0.0

    // Objets
    private val inventory = EnumMap<Item, Int>(Item::class.java)
    fun itemCount(item: Item): Int = inventory[item] ?: 0
    var lure: Lure? = null
        private set
    var glue: GlueTrap? = null
        private set
    var adrenalineSeconds = 0.0
        private set
    /** Sous adrénaline : silencieux même en courant. */
    val isSilenced get() = adrenalineSeconds > 0.0

    // Caches bonus
    private val bonusList = ArrayList<Bonus>()
    val bonuses: List<Bonus> get() = bonusList
    private var nextBonusAtMeters = rollBonusGap()

    // Énergie (se recharge en courant) et poussée
    /** De 0 (vide) à 1 (poussée prête). */
    var energy = 0.0
        private set
    val canShove: Boolean get() = energy >= 1.0 && !isOver
    private var lastTrackDistance = 0.0

    // Distances utiles à l'écran (vibrations de proximité, bouton de tir)
    /** Zombie en chasse le plus proche (infini si aucun). */
    var nearestHunterMeters = Double.POSITIVE_INFINITY
        private set
    /** Zombie le plus proche, quel que soit son état. */
    var nearestZombieMeters = Double.POSITIVE_INFINITY
        private set

    // Mode survie
    /** Nombre de vagues déjà arrivées. */
    var wave = 0
        private set
    private var nextWaveAt = Tuning.SURVIVAL_WAVE_INTERVAL_S
    private var nextSupplyAt = Tuning.SURVIVAL_SUPPLY_INTERVAL_S

    // Mode lièvre
    private val pacerSpeedMps = 1000.0 / settings.targetPaceSecPerKm
    /** Distance parcourue par le lièvre sur ton propre parcours. */
    var pacerDistanceMeters = 0.0
        private set
    /** Ton avance sur le lièvre (négative s'il est devant). */
    val pacerGapMeters: Double get() = track.distanceMeters - pacerDistanceMeters
    /** Position du lièvre (null hors mode lièvre). */
    val pacerPosition: LatLon? get() = if (settings.mode == GameMode.TRAINING) track.pointAt(pacerDistanceMeters) else null
    private var pacerAhead = false

    /** Parcours et distance du joueur. */
    val track = Track()

    private val chaseSpeedMps = settings.difficulty.chaseSpeedKmh / 3.6 * settings.period.chaseSpeedFactor
    private val wanderSpeedMps = Tuning.WANDER_SPEED_KMH / 3.6
    private val loseTrackMeters = Tuning.LOSE_TRACK_RADIUS_M * settings.period.loseTrackFactor

    // ------------------------------------------------------------------ Actions du joueur

    /**
     * Utilise un objet de l'inventaire à la position du joueur.
     * Retourne false s'il n'y en a pas (ou si un leurre / une glu est déjà posé).
     */
    fun useItem(item: Item, player: LatLon): Boolean {
        if (isOver || itemCount(item) <= 0) return false
        when (item) {
            Item.LURE -> {
                if (lure != null) return false
                lure = Lure(player)
            }
            Item.GLUE -> {
                if (glue != null) return false
                glue = GlueTrap(player)
            }
            Item.ADRENALINE -> adrenalineSeconds = Tuning.ADRENALINE_DURATION_S
            Item.EXTRA_LIFE, Item.AMMO -> return false // vie : utilisée dès qu'elle est trouvée ; munitions : via [shoot]
        }
        inventory[item] = itemCount(item) - 1
        return true
    }

    /** Zombie qu'un tir toucherait (le plus proche à portée), ou null (hors de portée, plus de munitions). */
    fun shootTarget(player: LatLon): Zombie? {
        if (isOver || itemCount(Item.AMMO) <= 0) return null
        return horde.filter { GeoMath.distanceMeters(it.position, player) <= Tuning.SHOOT_RANGE_M }
            .minByOrNull { GeoMath.distanceMeters(it.position, player) }
    }

    /** Abat le zombie le plus proche à portée. Retourne sa position, ou null si rien à abattre. */
    fun shoot(player: LatLon): LatLon? {
        val target = shootTarget(player) ?: return null
        horde.remove(target)
        inventory[Item.AMMO] = itemCount(Item.AMMO) - 1
        return target.position
    }

    /**
     * Repousse et sonne les zombies proches (énergie pleine requise). Retourne le nombre de zombies
     * repoussés ; s'il n'y a personne à portée, l'énergie n'est pas gaspillée.
     */
    fun shove(player: LatLon): Int {
        if (!canShove) return 0
        val targets = horde.filter { GeoMath.distanceMeters(it.position, player) < Tuning.SHOVE_RADIUS_M }
        if (targets.isEmpty()) return 0
        energy = 0.0
        for (zombie in targets) {
            val dist = GeoMath.distanceMeters(zombie.position, player)
            val bearing = if (dist < 0.5) random.nextDouble() * 2 * PI else GeoMath.bearingRad(player, zombie.position)
            zombie.position = GeoMath.destination(player, bearing, dist + Tuning.SHOVE_DISTANCE_M)
            zombie.stunSeconds = Tuning.SHOVE_STUN_S
            navigator.onDisplaced(zombie)
        }
        return targets.size
    }

    // ------------------------------------------------------------------ Boucle de jeu

    /** Fait avancer la partie de [dtSeconds] secondes ; [nowMs] date le point du tracé. */
    fun tick(player: LatLon, playerSpeedKmh: Double, dtSeconds: Double, nowMs: Long = 0L): List<GameEvent> {
        if (isOver) return emptyList()
        val events = mutableListOf<GameEvent>()
        if (zoneCenter == null) zoneCenter = player
        elapsedSeconds += dtSeconds
        invulnerableSeconds = (invulnerableSeconds - dtSeconds).coerceAtLeast(0.0)
        updateEffects(dtSeconds, events)
        track.add(player, nowMs)

        if (settings.mode == GameMode.TRAINING) {
            updatePacer(events)
            return events
        }

        chargeEnergy(events)
        navigator.beginTick(player)
        if (settings.mode == GameMode.SURVIVAL) spawnSurvival(player, events)

        val isLoud = playerSpeedKmh > Tuning.NOISE_THRESHOLD_KMH && !isSilenced
        val activeLure = lure
        val activeGlue = glue
        val hunters = ArrayList<Zombie>()
        nearestHunterMeters = Double.POSITIVE_INFINITY
        nearestZombieMeters = Double.POSITIVE_INFINITY

        // 1. Détection et déplacement des zombies
        for (zombie in horde) {
            zombie.alertSeconds = (zombie.alertSeconds - dtSeconds).coerceAtLeast(0.0)
            val dist = GeoMath.distanceMeters(zombie.position, player)

            // Sonné par une poussée : il ne fait rien
            if (zombie.stunSeconds > 0.0) {
                zombie.stunSeconds = (zombie.stunSeconds - dtSeconds).coerceAtLeast(0.0)
                trackNearest(zombie, dist)
                continue
            }

            // Le leurre détourne les zombies proches… sauf ceux qui voient le joueur
            if (activeLure != null && zombie.state != ZombieState.LURED && dist >= Tuning.VISUAL_RADIUS_M &&
                GeoMath.distanceMeters(zombie.position, activeLure.position) < Tuning.LURE_RADIUS_M
            ) {
                zombie.state = ZombieState.LURED
                zombie.wanderTarget = null
            }

            when (zombie.state) {
                ZombieState.WANDERING -> if (detects(dist, isLoud)) startChasing(zombie, events)
                ZombieState.LURED -> if (dist < Tuning.VISUAL_RADIUS_M) startChasing(zombie, events)
                ZombieState.CHASING -> if (losesTrack(zombie, dist)) zombie.state = ZombieState.WANDERING
            }

            // Dans la glu, tout zombie avance au ralenti
            val slowed = activeGlue != null &&
                GeoMath.distanceMeters(zombie.position, activeGlue.position) < Tuning.GLUE_RADIUS_M
            val factor = if (slowed) Tuning.GLUE_SPEED_FACTOR else 1.0

            when (zombie.state) {
                ZombieState.CHASING -> {
                    navigator.chase(zombie, player, chaseStep(zombie, dtSeconds) * factor)
                    hunters += zombie
                    if (GeoMath.distanceMeters(zombie.position, player) < Tuning.HIT_RADIUS_M) {
                        touchPlayer(zombie, events)
                        if (isOver) return events
                    }
                }
                ZombieState.LURED -> {
                    val target = activeLure?.position
                    if (target != null && GeoMath.distanceMeters(zombie.position, target) > Tuning.LURE_REACHED_M) {
                        navigator.chase(zombie, target, chaseStep(zombie, dtSeconds) * factor)
                    }
                }
                ZombieState.WANDERING -> navigator.wander(zombie, wanderSpeedMps * dtSeconds * factor)
            }
            trackNearest(zombie, GeoMath.distanceMeters(zombie.position, player))
        }

        // 2. Effet de meute : chaque chasseur entraîne les zombies errants proches
        for (hunter in hunters) {
            if (hunter.state != ZombieState.CHASING) continue
            for (other in horde) {
                if (other.state == ZombieState.WANDERING && other.stunSeconds <= 0.0 &&
                    GeoMath.distanceMeters(hunter.position, other.position) < Tuning.PACK_RADIUS_M
                ) {
                    startChasing(other, events)
                }
            }
        }

        // 3. Ramassage des sacs (et de leur contenu)
        val collected = remaining.filter { GeoMath.distanceMeters(player, it.position) < Tuning.OBJECTIVE_RADIUS_M }
        for (objective in collected) {
            remaining.remove(objective)
            score++
            events += GameEvent.ObjectiveCollected(objective)
            val guaranteedItem = settings.mode == GameMode.SURVIVAL // les ravitaillements contiennent toujours un objet
            if (guaranteedItem || random.nextDouble() < Tuning.ITEM_CHANCE) grantItem(rollItem(), events)
        }
        // Les sacs apparaissent un par un : le suivant près de l'endroit où le joueur est arrivé
        if (settings.mode.hasExtraction && remaining.isEmpty() && score < objectiveTotal) {
            val bag = Objective(spawnReachable(player, bagRange()))
            remaining += bag
            events += GameEvent.ObjectiveSpawned(bag)
        }

        // 4. Caches bonus
        if (spawnBonuses) updateBonuses(player, dtSeconds, events)

        // 5. Extraction (modes classique et défi)
        if (settings.mode.hasExtraction) {
            if (!extractionUnlocked && score >= objectiveTotal) {
                extractionUnlocked = true
                if (extraction == null) extraction = spawnReachable(player, bagRange())
                events += GameEvent.ExtractionUnlocked
            }
            val exit = extraction
            if (extractionUnlocked && exit != null && GeoMath.distanceMeters(player, exit) < Tuning.EXTRACTION_RADIUS_M) {
                isOver = true
                events += GameEvent.Victory
            }
        }
        return events
    }

    private fun trackNearest(zombie: Zombie, dist: Double) {
        if (dist < nearestZombieMeters) nearestZombieMeters = dist
        if (zombie.state == ZombieState.CHASING && zombie.stunSeconds <= 0.0 && dist < nearestHunterMeters) {
            nearestHunterMeters = dist
        }
    }

    private fun detects(distMeters: Double, playerIsLoud: Boolean) =
        distMeters < Tuning.VISUAL_RADIUS_M || (playerIsLoud && distMeters < Tuning.HEARING_RADIUS_M)

    /** Les traqueurs ne lâchent jamais ; les zombies alertés par un hurlement non plus, un temps. */
    private fun losesTrack(zombie: Zombie, distMeters: Double) =
        distMeters > loseTrackMeters && zombie.type != ZombieType.STALKER && zombie.alertSeconds <= 0.0

    private fun chaseStep(zombie: Zombie, dtSeconds: Double) =
        chaseSpeedMps * zombie.speedFactor * zombie.type.speedMultiplier * dtSeconds

    private fun startChasing(zombie: Zombie, events: MutableList<GameEvent>) {
        zombie.state = ZombieState.CHASING
        zombie.wanderTarget = null
        if (zombie.type == ZombieType.SCREAMER && !zombie.hasScreamed) {
            // Le hurleur alerte toute la horde autour de lui
            zombie.hasScreamed = true
            events += GameEvent.Scream(zombie.position)
            for (other in horde) {
                if (other !== zombie && other.state == ZombieState.WANDERING &&
                    GeoMath.distanceMeters(other.position, zombie.position) < Tuning.SCREAM_RADIUS_M
                ) {
                    other.state = ZombieState.CHASING
                    other.wanderTarget = null
                    other.alertSeconds = Tuning.ALERT_S
                }
            }
        }
    }

    private fun touchPlayer(zombie: Zombie, events: MutableList<GameEvent>) {
        // Le zombie est toujours repoussé, pour laisser au joueur une chance de fuir
        zombie.position = GeoMath.destination(zombie.position, random.nextDouble() * 2 * PI, Tuning.HIT_PUSHBACK_M)
        navigator.onDisplaced(zombie)
        // Juste après une morsure, une horde qui converge ne peut pas prendre plusieurs vies d'un coup
        if (isInvulnerable) return

        lives--
        hits++
        invulnerableSeconds = Tuning.INVULNERABILITY_S
        events += GameEvent.PlayerHit(lives)
        if (lives <= 0) {
            isOver = true
            events += GameEvent.Defeat
        }
    }

    private fun updateEffects(dtSeconds: Double, events: MutableList<GameEvent>) {
        if (adrenalineSeconds > 0.0) {
            adrenalineSeconds -= dtSeconds
            if (adrenalineSeconds <= 0.0) {
                adrenalineSeconds = 0.0
                events += GameEvent.AdrenalineExpired
            }
        }
        glue?.let {
            it.remainingSeconds -= dtSeconds
            if (it.remainingSeconds <= 0.0) {
                glue = null
                events += GameEvent.GlueExpired
            }
        }
        val active = lure ?: return
        active.remainingSeconds -= dtSeconds
        if (active.remainingSeconds <= 0.0) {
            lure = null
            for (zombie in horde) {
                if (zombie.state == ZombieState.LURED) {
                    zombie.state = ZombieState.WANDERING
                    zombie.wanderTarget = null
                }
            }
            events += GameEvent.LureExpired
        }
    }

    /** L'énergie se recharge avec la distance courue. */
    private fun chargeEnergy(events: MutableList<GameEvent>) {
        val moved = track.distanceMeters - lastTrackDistance
        lastTrackDistance = track.distanceMeters
        if (energy >= 1.0 || moved <= 0.0) return
        energy = (energy + moved / Tuning.SHOVE_CHARGE_M).coerceAtMost(1.0)
        if (energy >= 1.0) events += GameEvent.ShoveReady
    }

    /** Une cache apparaît régulièrement devant le joueur, puis disparaît si personne ne la prend. */
    private fun updateBonuses(player: LatLon, dtSeconds: Double, events: MutableList<GameEvent>) {
        if (track.distanceMeters >= nextBonusAtMeters) {
            nextBonusAtMeters = track.distanceMeters + rollBonusGap()
            if (bonusList.size < Tuning.MAX_BONUSES) {
                val center = zoneCenter ?: player
                val position = spawner.reachable(
                    player, Tuning.BONUS_MIN_M, Tuning.BONUS_MAX_M,
                    center, settings.gameRadiusMeters + Tuning.ZOMBIE_SPAWN_MARGIN_M,
                    heading = track.heading(Tuning.HEADING_SAMPLE_M),
                    aheadRad = Math.toRadians(Tuning.BONUS_AHEAD_DEG),
                )
                val bonus = Bonus(position, rollBonusItem())
                bonusList += bonus
                events += GameEvent.BonusSpotted(bonus)
            }
        }
        val iterator = bonusList.iterator()
        while (iterator.hasNext()) {
            val bonus = iterator.next()
            bonus.remainingSeconds -= dtSeconds
            when {
                GeoMath.distanceMeters(player, bonus.position) < Tuning.OBJECTIVE_RADIUS_M -> {
                    iterator.remove()
                    events += GameEvent.BonusCollected(bonus)
                    grantItem(bonus.item, events)
                }
                bonus.remainingSeconds <= 0.0 -> {
                    iterator.remove()
                    events += GameEvent.BonusExpired(bonus)
                }
            }
        }
    }

    /** Mode lièvre : il part après ton avance de départ et suit ton parcours à l'allure visée. */
    private fun updatePacer(events: MutableList<GameEvent>) {
        pacerDistanceMeters = (elapsedSeconds - Tuning.PACER_HEAD_START_S).coerceAtLeast(0.0) * pacerSpeedMps
        val gap = pacerGapMeters
        if (!pacerAhead && gap < 0.0) {
            pacerAhead = true
            events += GameEvent.PacerPassedYou
        } else if (pacerAhead && gap >= 0.0) {
            pacerAhead = false
            events += GameEvent.YouPassedPacer
        }
    }

    /** Distances (par les rues) entre le joueur et le prochain sac ou l'extraction, selon la zone. */
    private fun bagRange(): Pair<Double, Double> {
        val radius = settings.gameRadiusMeters
        return (radius * Tuning.BAG_MIN_RATIO).coerceIn(Tuning.BAG_MIN_FLOOR_M, Tuning.BAG_MIN_CAP_M) to
            (radius * Tuning.BAG_MAX_RATIO).coerceIn(Tuning.BAG_MAX_FLOOR_M, Tuning.BAG_MAX_CAP_M)
    }

    private fun spawnReachable(player: LatLon, range: Pair<Double, Double>): LatLon =
        spawner.reachable(player, range.first, range.second, zoneCenter ?: player, settings.gameRadiusMeters)

    private fun rollBonusGap() =
        Tuning.BONUS_EVERY_MIN_M + random.nextDouble() * (Tuning.BONUS_EVERY_MAX_M - Tuning.BONUS_EVERY_MIN_M)

    /** Contenu d'un sac ou d'un ravitaillement. */
    private fun rollItem(): Item = weighted(ITEM_WEIGHTS)

    /** Contenu d'une cache bonus (plus de munitions et de glu). */
    private fun rollBonusItem(): Item = weighted(BONUS_WEIGHTS)

    private fun weighted(weights: List<Pair<Item, Int>>): Item {
        var roll = random.nextInt(weights.sumOf { it.second })
        for ((item, weight) in weights) {
            if (roll < weight) return item
            roll -= weight
        }
        return weights.first().first
    }

    private fun grantItem(item: Item, events: MutableList<GameEvent>) {
        events += GameEvent.ItemFound(receiveItem(item))
    }

    /** Range un objet (une vie bonus est utilisée tout de suite). Retourne l'objet réellement obtenu. */
    internal fun receiveItem(item: Item): Item {
        // Vie bonus inutile si les vies sont au maximum : remplacée par un autre objet
        val granted = if (item == Item.EXTRA_LIFE && lives >= Tuning.START_LIVES) {
            if (random.nextBoolean()) Item.LURE else Item.ADRENALINE
        } else {
            item
        }
        when (granted) {
            Item.EXTRA_LIFE -> lives++
            Item.AMMO -> inventory[granted] = itemCount(granted) + Tuning.AMMO_PER_PICKUP
            else -> inventory[granted] = itemCount(granted) + 1
        }
        return granted
    }

    /** Mode survie : une vague de zombies chaque minute, un ravitaillement régulièrement. */
    private fun spawnSurvival(player: LatLon, events: MutableList<GameEvent>) {
        if (elapsedSeconds >= nextWaveAt) {
            nextWaveAt += Tuning.SURVIVAL_WAVE_INTERVAL_S
            val count = (Tuning.SURVIVAL_WAVE_BASE + wave * Tuning.SURVIVAL_WAVE_GROWTH)
                .coerceAtMost(Tuning.MAX_ZOMBIES - horde.size)
            wave++
            if (count > 0) {
                horde += spawner.zombies(player, Tuning.SURVIVAL_WAVE_MIN_M, Tuning.SURVIVAL_WAVE_MAX_M, count)
                events += GameEvent.WaveIncoming(wave, count)
            }
        }
        if (elapsedSeconds >= nextSupplyAt) {
            nextSupplyAt += Tuning.SURVIVAL_SUPPLY_INTERVAL_S
            val supply = Objective(
                spawner.reachable(
                    player, Tuning.SURVIVAL_SUPPLY_MIN_M, Tuning.SURVIVAL_SUPPLY_MAX_M,
                    zoneCenter ?: player, settings.gameRadiusMeters + Tuning.SURVIVAL_SUPPLY_MAX_M,
                )
            )
            remaining += supply
            events += GameEvent.SupplyDropped(supply)
        }
    }

    companion object {
        private val ITEM_WEIGHTS = listOf(
            Item.LURE to 28, Item.ADRENALINE to 28, Item.EXTRA_LIFE to 14, Item.AMMO to 18, Item.GLUE to 12,
        )
        private val BONUS_WEIGHTS = listOf(
            Item.LURE to 20, Item.ADRENALINE to 20, Item.EXTRA_LIFE to 10, Item.AMMO to 30, Item.GLUE to 20,
        )

        /**
         * Génère une nouvelle partie autour de la position de départ du joueur.
         *
         * Avec un plan des rues ([roads]), sacs, extraction et zombies sont placés sur des rues que le
         * joueur peut rejoindre et les zombies suivent le réseau ; sans plan, tout est placé au hasard
         * et les zombies vont en ligne droite. Les sacs apparaissent un par un : seul le premier
         * existe au départ.
         */
        fun create(
            settings: GameSettings,
            start: LatLon,
            random: Random = Random.Default,
            roads: RoadGraph? = null,
        ): GameEngine {
            val spawner = Spawner(roads, random)
            if (settings.mode == GameMode.TRAINING) {
                return GameEngine(
                    settings, emptyList(), emptyList(), extraction = null, random, StraightNavigator(random), spawner,
                    objectiveTotal = 0, zoneCenter = start,
                )
            }

            val radius = settings.gameRadiusMeters
            val spawnRadius = radius + Tuning.ZOMBIE_SPAWN_MARGIN_M
            val count = zombieCountFor(spawnRadius) * settings.period.zombieCountFactor *
                spawner.roadDensityFactor(start, spawnRadius)
            val zombies = spawner.zombies(start, Tuning.SAFE_START_RADIUS_M, spawnRadius, count.roundToInt())
            val navigator = if (spawner.usesRoads && roads != null) RoadNavigator(roads, random) else StraightNavigator(random)

            if (settings.mode == GameMode.SURVIVAL) {
                val supplies = List(Tuning.SURVIVAL_START_SUPPLIES) {
                    Objective(
                        spawner.reachable(
                            start, Tuning.SURVIVAL_SUPPLY_MIN_M, Tuning.SURVIVAL_SUPPLY_MAX_M,
                            start, radius + Tuning.SURVIVAL_SUPPLY_MAX_M,
                        )
                    )
                }
                return GameEngine(
                    settings, zombies, supplies, extraction = null, random, navigator, spawner,
                    objectiveTotal = 0, zoneCenter = start, spawnBonuses = true,
                )
            }

            val engine = GameEngine(
                settings, zombies, emptyList(), extraction = null, random, navigator, spawner,
                objectiveTotal = settings.objectiveCount, zoneCenter = start, spawnBonuses = true,
            )
            engine.remaining += Objective(engine.spawnReachable(start, engine.bagRange()))
            return engine
        }

        /** Nombre de zombies pour garder la même densité de horde, quelle que soit la zone. */
        fun zombieCountFor(spawnRadiusMeters: Double): Int {
            val radiusKm = spawnRadiusMeters / 1000
            return (PI * radiusKm * radiusKm * Tuning.ZOMBIE_DENSITY_PER_KM2).roundToInt()
        }
    }
}
