package com.example.zombie_map.game

import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

/** Le défi du jour : mêmes réglages et même tirage pour tout le monde à une date donnée. */
object DailyChallenge {

    data class Challenge(val date: LocalDate, val settings: GameSettings, val seed: Long)

    fun forDate(date: LocalDate): Challenge {
        val seed = date.toEpochDay() * 6_364_136_223_846_793_005L + 1_442_695_040_888_963_407L
        val random = Random(seed)
        val difficulty = when (random.nextInt(10)) {
            in 0..2 -> Difficulty.EASY
            in 3..7 -> Difficulty.NORMAL
            else -> Difficulty.HARD
        }
        val radius = listOf(500.0, 1_000.0, 1_000.0, 1_500.0)[random.nextInt(4)]
        val bags = 3 + random.nextInt(5) // 3 à 7 sacs
        return Challenge(date, GameSettings(difficulty, radius, bags, GameMode.DAILY), seed)
    }
}

/** Badges à débloquer. */
enum class Badge {
    /** Terminer une partie. */
    FIRST_RUN,
    /** Gagner une partie. */
    FIRST_WIN,
    /** S'échapper (victoire) après avoir couru au moins 5 km. */
    ESCAPE_5K,
    /** Courir 10 km en une seule partie. */
    TEN_K,
    /** Cumuler la distance d'un marathon. */
    MARATHON,
    /** Récupérer 50 sacs au total. */
    BAGS_50,
    /** Gagner en difficulté Enragés. */
    HARD_WIN,
    /** Gagner sans être mordu. */
    FLAWLESS,
    /** Gagner avec une seule vie restante. */
    CLOSE_CALL,
    /** Tenir 10 minutes en mode survie. */
    SURVIVOR_10,
    /** Réussir le défi du jour 3 jours d'affilée. */
    DAILY_STREAK_3,
    /** Finir devant le lièvre après au moins 3 km. */
    PACER_BEATEN,
}

object Achievements {
    const val ESCAPE_METERS = 5_000.0
    const val TEN_K_METERS = 10_000.0
    const val MARATHON_METERS = 42_195.0
    const val BAGS_GOAL = 50
    const val SURVIVOR_MS = 10 * 60 * 1000L
    const val STREAK_GOAL = 3
    const val PACER_METERS = 3_000.0

    /** Badges mérités d'après l'historique (cumuls archivés compris). */
    fun unlocked(board: ScoreBoard, zone: ZoneId = ZoneId.systemDefault()): Set<Badge> {
        val records = board.records
        val wins = records.filter { it.isZombieVictory }
        return buildSet {
            if (board.gamesPlayed > 0) add(Badge.FIRST_RUN)
            if (board.victories > 0) add(Badge.FIRST_WIN)
            if (wins.any { it.distanceMeters >= ESCAPE_METERS }) add(Badge.ESCAPE_5K)
            if (records.any { it.distanceMeters >= TEN_K_METERS }) add(Badge.TEN_K)
            if (board.totalDistanceMeters >= MARATHON_METERS) add(Badge.MARATHON)
            if (board.totalBags >= BAGS_GOAL) add(Badge.BAGS_50)
            if (wins.any { it.difficulty == Difficulty.HARD }) add(Badge.HARD_WIN)
            if (wins.any { it.hits == 0 }) add(Badge.FLAWLESS)
            if (wins.any { it.hits >= Tuning.START_LIVES - 1 }) add(Badge.CLOSE_CALL)
            if (records.any { it.mode == GameMode.SURVIVAL && it.durationMs >= SURVIVOR_MS }) add(Badge.SURVIVOR_10)
            if (board.longestDailyStreak(zone) >= STREAK_GOAL) add(Badge.DAILY_STREAK_3)
            if (records.any { it.mode == GameMode.TRAINING && it.victory && it.distanceMeters >= PACER_METERS }) {
                add(Badge.PACER_BEATEN)
            }
        }
    }
}

/** Rang du joueur selon les kilomètres cumulés. */
enum class Rank(val minKm: Double) {
    PREY(0.0),
    RUNNER(5.0),
    SURVIVOR(20.0),
    VETERAN(50.0),
    LEGEND(100.0),
    IMMORTAL(250.0),
}

object Progression {

    /** Rang actuel, rang suivant (null au sommet) et progression vers lui (0 à 1). */
    data class Status(val rank: Rank, val next: Rank?, val progress: Double, val kmToNext: Double)

    fun status(totalKm: Double): Status {
        val rank = Rank.entries.last { totalKm >= it.minKm }
        val next = Rank.entries.getOrNull(rank.ordinal + 1)
            ?: return Status(rank, null, 1.0, 0.0)
        val progress = ((totalKm - rank.minKm) / (next.minKm - rank.minKm)).coerceIn(0.0, 1.0)
        return Status(rank, next, progress, (next.minKm - totalKm).coerceAtLeast(0.0))
    }
}
