package com.example.zombie_map.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class GameEngineTest {

    private val start = LatLon(48.8566, 2.3522)
    private val silent = 3.0  // km/h
    private val loud = 8.0    // km/h

    private fun at(northMeters: Double, eastMeters: Double = 0.0) = GeoMath.offset(start, northMeters, eastMeters)

    private fun zombie(northMeters: Double, eastMeters: Double = 0.0, chasing: Boolean = false, speedFactor: Double = 1.0) =
        at(northMeters, eastMeters).let { p ->
            Zombie(p, p, speedFactor).apply { if (chasing) state = ZombieState.CHASING }
        }

    /** Partie contrôlée : sacs et extraction loin du joueur sauf indication contraire. */
    private fun engine(
        zombies: List<Zombie> = emptyList(),
        objectives: List<Objective> = listOf(Objective(at(0.0, 5_000.0))),
        extraction: LatLon = at(0.0, -5_000.0),
        difficulty: Difficulty = Difficulty.NORMAL,
    ) = GameEngine(GameSettings(difficulty), zombies, objectives, extraction, Random(1))

    // ------------------------------------------------------------ Détection

    @Test
    fun `un joueur silencieux n'est pas entendu de loin`() {
        val z = zombie(100.0)
        engine(listOf(z)).tick(start, silent, 0.1)
        assertEquals(ZombieState.WANDERING, z.state)
    }

    @Test
    fun `un joueur bruyant est entendu dans le rayon d'ecoute`() {
        val z = zombie(150.0)
        engine(listOf(z)).tick(start, loud, 0.1)
        assertEquals(ZombieState.CHASING, z.state)
    }

    @Test
    fun `un joueur bruyant n'est pas entendu au-dela du rayon d'ecoute`() {
        val z = zombie(250.0)
        engine(listOf(z)).tick(start, loud, 0.1)
        assertEquals(ZombieState.WANDERING, z.state)
    }

    @Test
    fun `l'ouie porte aussi loin vers l'est que vers le nord`() {
        val north = zombie(190.0)
        val east = zombie(0.0, 190.0)
        engine(listOf(north, east)).tick(start, loud, 0.1)
        assertEquals(ZombieState.CHASING, north.state)
        assertEquals(ZombieState.CHASING, east.state)
    }

    @Test
    fun `un zombie voit meme un joueur silencieux de pres`() {
        val z = zombie(15.0)
        engine(listOf(z)).tick(start, silent, 0.1)
        assertEquals(ZombieState.CHASING, z.state)
    }

    // ------------------------------------------------------------ Poursuite

    @Test
    fun `un zombie chasse a la vitesse de la difficulte`() {
        val z = zombie(100.0, chasing = true)
        engine(listOf(z), difficulty = Difficulty.NORMAL).tick(start, silent, 1.0)
        // 10 km/h = 2,78 m/s
        assertEquals(100.0 - 10.0 / 3.6, GeoMath.distanceMeters(z.position, start), 0.01)
    }

    @Test
    fun `chaque zombie a sa propre vitesse`() {
        val z = zombie(100.0, chasing = true, speedFactor = 1.3)
        engine(listOf(z), difficulty = Difficulty.HARD).tick(start, silent, 1.0)
        // 22 km/h × 1,3 = 7,94 m/s
        assertEquals(100.0 - 22.0 * 1.3 / 3.6, GeoMath.distanceMeters(z.position, start), 0.01)
    }

    @Test
    fun `un zombie abandonne la poursuite au-dela de 300 m`() {
        val z = zombie(350.0, chasing = true)
        engine(listOf(z)).tick(start, loud, 0.1)
        assertEquals(ZombieState.WANDERING, z.state)
    }

    @Test
    fun `un chasseur entraine les zombies proches dans la meute`() {
        val hunter = zombie(15.0)     // voit le joueur
        val nearby = zombie(95.0)     // à ~80 m du chasseur
        val farther = zombie(165.0)   // à ~150 m du chasseur
        engine(listOf(hunter, nearby, farther)).tick(start, silent, 0.1)
        assertEquals(ZombieState.CHASING, hunter.state)
        assertEquals(ZombieState.CHASING, nearby.state)
        assertEquals(ZombieState.WANDERING, farther.state)
    }

    @Test
    fun `un zombie errant reste autour de son point d'apparition`() {
        val z = zombie(0.0, 3_000.0)
        val game = engine(listOf(z))
        repeat(2_400) { game.tick(start, silent, 0.5) } // 20 minutes
        assertTrue(GeoMath.distanceMeters(z.home, z.position) <= Tuning.WANDER_RADIUS_M + 0.01)
    }

    // ------------------------------------------------------------ Vies

    @Test
    fun `une morsure coute une vie et repousse le zombie`() {
        val z = zombie(3.0, chasing = true)
        val game = engine(listOf(z))
        val events = game.tick(start, silent, 0.1)
        assertEquals(2, game.lives)
        assertTrue(events.contains(GameEvent.PlayerHit(2)))
        assertEquals(30.0, GeoMath.distanceMeters(z.position, start), 5.0)
        assertFalse(game.isOver)
    }

    @Test
    fun `une horde qui converge ne prend qu'une vie a la fois`() {
        val horde = listOf(zombie(1.0, chasing = true), zombie(-1.0, chasing = true), zombie(0.0, 1.0, chasing = true))
        val game = engine(horde)
        val events = game.tick(start, silent, 0.1)
        assertEquals(2, game.lives)
        assertEquals(1, events.count { it is GameEvent.PlayerHit })
        assertTrue(game.isInvulnerable)
        // Tous les zombies au contact ont quand même été repoussés
        horde.forEach { assertTrue(GeoMath.distanceMeters(it.position, start) > 20.0) }
    }

    @Test
    fun `l'invulnerabilite dure 3 secondes`() {
        val z = zombie(1.0, chasing = true)
        val game = engine(listOf(z))
        game.tick(start, silent, 0.1) // morsure → 2 vies

        z.position = at(1.0)
        game.tick(start, silent, 2.0) // encore invulnérable : repoussé sans dégât
        assertEquals(2, game.lives)

        z.position = at(250.0)
        game.tick(start, silent, 1.0) // l'invulnérabilité expire
        assertFalse(game.isInvulnerable)

        z.position = at(1.0)
        game.tick(start, silent, 0.1)
        assertEquals(1, game.lives)
    }

    @Test
    fun `trois morsures espacees et c'est perdu`() {
        val z = zombie(1.0, chasing = true)
        val game = engine(listOf(z))
        var events = emptyList<GameEvent>()
        repeat(3) {
            z.position = at(1.0)
            events = game.tick(start, silent, 0.1)
            z.position = at(250.0)
            game.tick(start, silent, Tuning.INVULNERABILITY_S) // le temps de souffler
        }
        assertEquals(0, game.lives)
        assertEquals(3, game.hits)
        assertTrue(game.isOver)
        assertEquals(GameEvent.Defeat, events.last())
        assertTrue(game.tick(start, silent, 0.1).isEmpty()) // plus rien ne se passe ensuite
    }

    // ------------------------------------------------------------ Tracé

    @Test
    fun `la partie enregistre le parcours et la distance du joueur`() {
        val game = engine()
        game.tick(start, silent, 1.0)
        game.tick(at(2.0), silent, 1.0)  // bruit GPS : ignoré
        game.tick(at(10.0), silent, 1.0)
        game.tick(at(10.0, 10.0), silent, 1.0)
        assertEquals(3, game.track.points.size)
        assertEquals(20.0, game.track.distanceMeters, 0.01)
    }

    // ------------------------------------------------------------ Sacs et extraction

    @Test
    fun `l'extraction s'ouvre apres tous les sacs puis donne la victoire`() {
        val bagNearStart = Objective(at(10.0))
        val farBag = Objective(at(2_000.0))
        val game = engine(objectives = listOf(bagNearStart, farBag), extraction = at(-10.0))

        // Premier sac ramassé (peut-être avec un objet) ; extraction toute proche mais encore verrouillée
        val first = game.tick(start, silent, 0.1)
        assertEquals(listOf(GameEvent.ObjectiveCollected(bagNearStart)), first.filterIsInstance<GameEvent.ObjectiveCollected>())
        assertFalse(first.contains(GameEvent.Victory))
        assertEquals(1, game.score)
        assertFalse(game.extractionUnlocked)

        // Dernier sac → extraction déverrouillée
        val second = game.tick(farBag.position, silent, 0.1)
        assertTrue(second.contains(GameEvent.ObjectiveCollected(farBag)))
        assertTrue(second.contains(GameEvent.ExtractionUnlocked))
        assertFalse(game.isOver)

        // Retour à l'extraction → victoire
        val third = game.tick(start, silent, 0.1)
        assertEquals(listOf<GameEvent>(GameEvent.Victory), third)
        assertTrue(game.isOver)
    }

    @Test
    fun `on ramasse un sac des qu'on entre dans son halo`() {
        val bag = Objective(at(19.0))
        val game = engine(objectives = listOf(bag, Objective(at(3_000.0))))
        game.tick(start, silent, 0.1)
        assertEquals(1, game.score)
    }

    // ------------------------------------------------------------ Génération d'une partie

    @Test
    fun `une nouvelle partie respecte les reglages du menu`() {
        val settings = GameSettings(Difficulty.EASY, gameRadiusMeters = 1_000.0, objectiveCount = 7)
        val game = GameEngine.create(settings, start, Random(7))

        // Un seul sac au départ (25 à 60 % du rayon), les suivants apparaissent un par un
        assertEquals(1, game.remainingObjectives.size)
        assertEquals(7, game.objectiveTotal)
        assertTrue(GeoMath.distanceMeters(start, game.remainingObjectives.single().position) in 249.9..600.1)
        // L'extraction n'apparaît qu'une fois tous les sacs ramassés
        assertNull(game.extraction)

        val spawnRadius = 1_000.0 + Tuning.ZOMBIE_SPAWN_MARGIN_M
        assertEquals(GameEngine.zombieCountFor(spawnRadius), game.zombies.size)
        game.zombies.forEach {
            assertTrue(GeoMath.distanceMeters(start, it.position) in 49.9..spawnRadius + 0.1) // zone sûre au départ
            assertTrue(it.speedFactor in 0.8..1.3)
            assertEquals(ZombieState.WANDERING, it.state)
        }
        assertEquals(3, game.lives)
        assertEquals(0, game.score)
    }

    @Test
    fun `les sacs apparaissent un par un pres du joueur, puis l'extraction`() {
        val game = GameEngine.create(GameSettings(Difficulty.EASY, 500.0, objectiveCount = 3), start, Random(2))
        repeat(3) { i ->
            val bag = game.remainingObjectives.single()
            val events = game.tick(bag.position, silent, 0.1)
            assertTrue(events.contains(GameEvent.ObjectiveCollected(bag)))
            if (i < 2) {
                // Le suivant apparaît à 125–300 m (par les rues) de l'endroit où le joueur est arrivé
                val next = events.filterIsInstance<GameEvent.ObjectiveSpawned>().single().objective
                assertEquals(listOf(next), game.remainingObjectives)
                assertTrue(GeoMath.distanceMeters(bag.position, next.position) in 124.9..300.1)
                assertFalse(game.extractionUnlocked)
            } else {
                assertTrue(events.contains(GameEvent.ExtractionUnlocked))
                assertTrue(game.remainingObjectives.isEmpty())
                assertTrue(GeoMath.distanceMeters(bag.position, game.extraction!!) in 124.9..300.1)
            }
        }
        assertTrue(game.tick(game.extraction!!, silent, 0.1).contains(GameEvent.Victory))
    }

    @Test
    fun `la densite de horde reste celle de la version precedente`() {
        // Zone 500 m (+1 km de marge) et zone 5 km (+1 km)
        assertEquals(170, GameEngine.zombieCountFor(1_500.0))
        assertEquals(2_714, GameEngine.zombieCountFor(6_000.0))
    }
}
