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

/** Leurre posé par le joueur. */
class Lure(val position: LatLon) {
    var remainingSeconds = Tuning.LURE_DURATION_S
        internal set
}

/** Ce qui s'est passé pendant un [GameEngine.tick], pour que l'écran réagisse (HUD, vibration…). */
sealed interface GameEvent {
    data class ObjectiveCollected(val objective: Objective) : GameEvent
    data class ItemFound(val item: Item) : GameEvent
    data object ExtractionUnlocked : GameEvent
    data class PlayerHit(val livesLeft: Int) : GameEvent
    data class Scream(val position: LatLon) : GameEvent
    data object LureExpired : GameEvent
    data object AdrenalineExpired : GameEvent
    data class WaveIncoming(val wave: Int, val count: Int) : GameEvent
    data class SupplyDropped(val objective: Objective) : GameEvent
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
    /** Point d'extraction (aucun en mode survie). */
    val extraction: LatLon?,
    private val random: Random = Random.Default,
    private val navigator: ZombieNavigator = StraightNavigator(random),
    private val spawner: Spawner = Spawner(null, random),
) {
    private val horde = ArrayList(zombies)
    val zombies: List<Zombie> get() = horde

    private val remaining = objectives.toMutableList()
    val remainingObjectives: List<Objective> get() = remaining
    val objectiveTotal = objectives.size

    /** true si les zombies suivent les rues (plan chargé), false s'ils vont en ligne droite. */
    val followsRoads: Boolean get() = navigator.followsRoads

    var score = 0
        private set
    var lives = Tuning.START_LIVES
        private set
    /** Morsures subies (badge « Intouchable »). */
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
    var adrenalineSeconds = 0.0
        private set
    /** Sous adrénaline : silencieux même en courant. */
    val isSilenced get() = adrenalineSeconds > 0.0

    // Mode survie
    /** Nombre de vagues déjà arrivées. */
    var wave = 0
        private set
    private var nextWaveAt = Tuning.SURVIVAL_WAVE_INTERVAL_S
    private var nextSupplyAt = Tuning.SURVIVAL_SUPPLY_INTERVAL_S

    /** Parcours et distance du joueur. */
    val track = Track()

    private val chaseSpeedMps = settings.difficulty.chaseSpeedKmh / 3.6
    private val wanderSpeedMps = Tuning.WANDER_SPEED_KMH / 3.6

    /**
     * Utilise un objet de l'inventaire à la position du joueur.
     * Retourne false s'il n'y en a pas (ou si un leurre est déjà posé).
     */
    fun useItem(item: Item, player: LatLon): Boolean {
        if (isOver || itemCount(item) <= 0) return false
        when (item) {
            Item.LURE -> {
                if (lure != null) return false
                lure = Lure(player)
            }
            Item.ADRENALINE -> adrenalineSeconds = Tuning.ADRENALINE_DURATION_S
            Item.EXTRA_LIFE -> return false // utilisée dès qu'elle est trouvée
        }
        inventory[item] = itemCount(item) - 1
        return true
    }

    /** Fait avancer la partie de [dtSeconds] secondes ; [nowMs] date le point du tracé. */
    fun tick(player: LatLon, playerSpeedKmh: Double, dtSeconds: Double, nowMs: Long = 0L): List<GameEvent> {
        if (isOver) return emptyList()
        val events = mutableListOf<GameEvent>()
        elapsedSeconds += dtSeconds
        invulnerableSeconds = (invulnerableSeconds - dtSeconds).coerceAtLeast(0.0)
        updateEffects(dtSeconds, events)
        track.add(player, nowMs)
        navigator.beginTick(player)
        if (settings.mode == GameMode.SURVIVAL) spawnSurvival(player, events)

        val isLoud = playerSpeedKmh > Tuning.NOISE_THRESHOLD_KMH && !isSilenced
        val activeLure = lure
        val hunters = ArrayList<Zombie>()

        // 1. Détection et déplacement des zombies
        for (zombie in horde) {
            zombie.alertSeconds = (zombie.alertSeconds - dtSeconds).coerceAtLeast(0.0)
            val dist = GeoMath.distanceMeters(zombie.position, player)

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

            when (zombie.state) {
                ZombieState.CHASING -> {
                    navigator.chase(zombie, player, chaseStep(zombie, dtSeconds))
                    hunters += zombie
                    if (GeoMath.distanceMeters(zombie.position, player) < Tuning.HIT_RADIUS_M) {
                        touchPlayer(zombie, events)
                        if (isOver) return events
                    }
                }
                ZombieState.LURED -> {
                    val target = activeLure?.position
                    if (target != null && GeoMath.distanceMeters(zombie.position, target) > Tuning.LURE_REACHED_M) {
                        navigator.chase(zombie, target, chaseStep(zombie, dtSeconds))
                    }
                }
                ZombieState.WANDERING -> navigator.wander(zombie, wanderSpeedMps * dtSeconds)
            }
        }

        // 2. Effet de meute : chaque chasseur entraîne les zombies errants proches
        for (hunter in hunters) {
            if (hunter.state != ZombieState.CHASING) continue
            for (other in horde) {
                if (other.state == ZombieState.WANDERING &&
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

        // 4. Extraction (pas en mode survie)
        val exit = extraction
        if (exit != null) {
            if (!extractionUnlocked && remaining.isEmpty()) {
                extractionUnlocked = true
                events += GameEvent.ExtractionUnlocked
            }
            if (extractionUnlocked && GeoMath.distanceMeters(player, exit) < Tuning.EXTRACTION_RADIUS_M) {
                isOver = true
                events += GameEvent.Victory
            }
        }
        return events
    }

    private fun detects(distMeters: Double, playerIsLoud: Boolean) =
        distMeters < Tuning.VISUAL_RADIUS_M || (playerIsLoud && distMeters < Tuning.HEARING_RADIUS_M)

    /** Les traqueurs ne lâchent jamais ; les zombies alertés par un hurlement non plus, un temps. */
    private fun losesTrack(zombie: Zombie, distMeters: Double) =
        distMeters > Tuning.LOSE_TRACK_RADIUS_M && zombie.type != ZombieType.STALKER && zombie.alertSeconds <= 0.0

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

    /** Leurre 40 %, adrénaline 40 %, vie 20 %. */
    private fun rollItem(): Item = when (random.nextInt(100)) {
        in 0 until 40 -> Item.LURE
        in 40 until 80 -> Item.ADRENALINE
        else -> Item.EXTRA_LIFE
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
        if (granted == Item.EXTRA_LIFE) lives++ else inventory[granted] = itemCount(granted) + 1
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
            val position = spawner.positions(player, Tuning.SURVIVAL_SUPPLY_MIN_M, Tuning.SURVIVAL_SUPPLY_MAX_M, 1).first().first
            val supply = Objective(position)
            remaining += supply
            events += GameEvent.SupplyDropped(supply)
        }
    }

    companion object {
        /**
         * Génère une nouvelle partie autour de la position de départ du joueur.
         *
         * Avec un plan des rues ([roads]), sacs, extraction et zombies sont placés sur des rues et
         * les zombies suivent le réseau ; sans plan, tout est placé au hasard et les zombies vont
         * en ligne droite.
         */
        fun create(
            settings: GameSettings,
            start: LatLon,
            random: Random = Random.Default,
            roads: RoadGraph? = null,
        ): GameEngine {
            val spawner = Spawner(roads, random)
            val radius = settings.gameRadiusMeters
            val safe = Tuning.SAFE_START_RADIUS_M
            val spawnRadius = radius + Tuning.ZOMBIE_SPAWN_MARGIN_M
            val zombies = spawner.zombies(start, safe, spawnRadius, zombieCountFor(spawnRadius))
            val navigator = if (spawner.usesRoads && roads != null) RoadNavigator(roads, random) else StraightNavigator(random)

            if (settings.mode == GameMode.SURVIVAL) {
                val supplies = spawner.positions(
                    start, Tuning.SURVIVAL_SUPPLY_MIN_M, Tuning.SURVIVAL_SUPPLY_MAX_M,
                    Tuning.SURVIVAL_START_SUPPLIES, distinct = true,
                ).map { Objective(it.first) }
                return GameEngine(settings, zombies, supplies, extraction = null, random, navigator, spawner)
            }

            val objectives = spawner.positions(start, safe, radius, settings.objectiveCount, distinct = true)
                .map { Objective(it.first) }
            val extraction = spawner.positions(start, radius * Tuning.EXTRACTION_MIN_RATIO, radius, 1).first().first
            return GameEngine(settings, zombies, objectives, extraction, random, navigator, spawner)
        }

        /** Nombre de zombies pour garder la même densité de horde, quelle que soit la zone. */
        fun zombieCountFor(spawnRadiusMeters: Double): Int {
            val radiusKm = spawnRadiusMeters / 1000
            return (PI * radiusKm * radiusKm * Tuning.ZOMBIE_DENSITY_PER_KM2).roundToInt()
        }
    }
}
