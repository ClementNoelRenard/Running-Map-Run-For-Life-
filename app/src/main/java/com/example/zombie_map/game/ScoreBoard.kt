package com.example.zombie_map.game

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** Résultat d'une partie terminée. */
data class GameRecord(
    val timestampMs: Long,
    val victory: Boolean,
    val durationMs: Long,
    val distanceMeters: Double,
    val bags: Int,
    val totalBags: Int,
    val difficulty: Difficulty,
    val radiusMeters: Int,
    val mode: GameMode = GameMode.CLASSIC,
    /** Morsures subies pendant la partie. */
    val hits: Int = 0,
    /** Mode lièvre : allure visée (s/km), 0 sinon. Victoire = fini devant le lièvre. */
    val paceSecPerKm: Int = 0,
) {
    /** Deux parties classiques ne sont comparables (record) qu'avec les mêmes réglages. */
    val settingsKey: Triple<Difficulty, Int, Int> get() = Triple(difficulty, radiusMeters, totalBags)

    /** Victoire contre les zombies (un entraînement réussi ne compte pas comme une victoire). */
    val isZombieVictory: Boolean get() = victory && mode.hasZombies

    fun date(zone: ZoneId): LocalDate = Instant.ofEpochMilli(timestampMs).atZone(zone).toLocalDate()
}

/** Cumuls des parties sorties de l'historique (pour que les totaux ne baissent jamais). */
data class Totals(val games: Int = 0, val victories: Int = 0, val distanceMeters: Double = 0.0, val bags: Int = 0) {
    operator fun plus(r: GameRecord) =
        Totals(games + 1, victories + if (r.isZombieVictory) 1 else 0, distanceMeters + r.distanceMeters, bags + r.bags)
}

/**
 * Historique des parties et records :
 * - classique : meilleur temps de victoire pour chaque combinaison de réglages ;
 * - survie : plus longue durée tenue, par difficulté ;
 * - défi du jour : meilleur temps du jour, et série de jours réussis.
 * Sans dépendance Android : la sauvegarde se fait via [encode] / [decode].
 */
class ScoreBoard(records: List<GameRecord> = emptyList(), archived: Totals = Totals()) {

    private val history = records.sortedBy { it.timestampMs }.toMutableList()
    val records: List<GameRecord> get() = history

    private var archived = archived

    val gamesPlayed get() = archived.games + history.size
    val victories get() = archived.victories + history.count { it.isZombieVictory }
    val totalDistanceMeters get() = archived.distanceMeters + history.sumOf { it.distanceMeters }
    val totalBags get() = archived.bags + history.sumOf { it.bags }

    /** Les [count] dernières parties, de la plus récente à la plus ancienne. */
    fun recent(count: Int): List<GameRecord> = history.asReversed().take(count)

    // ------------------------------------------------------------------ Classique

    /** Meilleure victoire classique (temps le plus court) avec ces réglages, ou null. */
    fun best(difficulty: Difficulty, radiusMeters: Int, totalBags: Int): GameRecord? =
        history.filter {
            it.mode == GameMode.CLASSIC && it.victory && it.settingsKey == Triple(difficulty, radiusMeters, totalBags)
        }.minByOrNull { it.durationMs }

    /** Un record classique par combinaison de réglages, du plus difficile au plus facile. */
    fun bests(): List<GameRecord> =
        history.filter { it.mode == GameMode.CLASSIC && it.victory }
            .groupBy { it.settingsKey }
            .values.map { runs -> runs.minBy { it.durationMs } }
            .sortedWith(
                compareByDescending<GameRecord> { it.difficulty.ordinal }
                    .thenByDescending { it.radiusMeters }
                    .thenByDescending { it.totalBags }
            )

    // ------------------------------------------------------------------ Survie

    /** Plus longue survie dans cette difficulté, ou null. */
    fun survivalBest(difficulty: Difficulty): GameRecord? =
        history.filter { it.mode == GameMode.SURVIVAL && it.difficulty == difficulty }.maxByOrNull { it.durationMs }

    /** Une plus longue survie par difficulté, de la plus difficile à la plus facile. */
    fun survivalBests(): List<GameRecord> =
        Difficulty.entries.reversed().mapNotNull { survivalBest(it) }

    // ------------------------------------------------------------------ Défi du jour

    /** Meilleur temps de victoire au défi de ce jour, ou null. */
    fun dailyBest(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): GameRecord? =
        history.filter { it.mode == GameMode.DAILY && it.victory && it.date(zone) == date }.minByOrNull { it.durationMs }

    private fun dailyWinDays(zone: ZoneId): Set<LocalDate> =
        history.filter { it.mode == GameMode.DAILY && it.victory }.map { it.date(zone) }.toSet()

    /** Jours d'affilée avec un défi réussi, jusqu'à aujourd'hui (ou hier, si celui du jour reste à faire). */
    fun dailyStreak(today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Int {
        val days = dailyWinDays(zone)
        var day = if (today in days) today else today.minusDays(1)
        var streak = 0
        while (day in days) {
            streak++
            day = day.minusDays(1)
        }
        return streak
    }

    /** Plus longue série de défis réussis jours après jours. */
    fun longestDailyStreak(zone: ZoneId = ZoneId.systemDefault()): Int {
        val days = dailyWinDays(zone).sorted()
        var best = 0
        var current = 0
        var previous: LocalDate? = null
        for (day in days) {
            current = if (previous != null && previous.plusDays(1) == day) current + 1 else 1
            best = maxOf(best, current)
            previous = day
        }
        return best
    }

    // ------------------------------------------------------------------ Objectif de la semaine

    /** Distance courue cette semaine (du lundi à [today] inclus), tous modes confondus. */
    fun weekDistanceMeters(today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Double {
        val monday = today.with(DayOfWeek.MONDAY)
        return history.filter {
            val day = it.date(zone)
            !day.isBefore(monday) && !day.isAfter(today)
        }.sumOf { it.distanceMeters }
    }

    // ------------------------------------------------------------------ Ajout

    /** Ajoute une partie. Retourne true si c'est un nouveau record pour son mode et ses réglages. */
    fun add(record: GameRecord, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val isNewRecord = when (record.mode) {
            GameMode.CLASSIC -> {
                val previous = best(record.difficulty, record.radiusMeters, record.totalBags)
                record.victory && (previous == null || record.durationMs < previous.durationMs)
            }
            GameMode.SURVIVAL -> {
                val previous = survivalBest(record.difficulty)
                record.durationMs > (previous?.durationMs ?: 0L)
            }
            GameMode.DAILY -> {
                val previous = dailyBest(record.date(zone), zone)
                record.victory && (previous == null || record.durationMs < previous.durationMs)
            }
            GameMode.TRAINING -> false
        }
        history += record
        trim()
        return isNewRecord
    }

    /** Limite la taille de l'historique en gardant toujours les records ; les cumuls sont conservés. */
    private fun trim() {
        if (history.size <= MAX_RECORDS) return
        val keep = (bests() + survivalBests() + history.filter { it.mode == GameMode.DAILY && it.victory }).toSet()
        val iterator = history.iterator()
        var toRemove = history.size - MAX_RECORDS
        while (toRemove > 0 && iterator.hasNext()) {
            val record = iterator.next()
            if (record !in keep) {
                archived += record
                iterator.remove()
                toRemove--
            }
        }
    }

    // ------------------------------------------------------------------ Sauvegarde

    /**
     * Première ligne : cumuls archivés ; puis une ligne par partie :
     * horodatage;victoire;durée;distance;sacs;total;difficulté;zone;mode;morsures;allure
     */
    fun encode(): String = buildString {
        append(String.format(Locale.ROOT, "#totals;%d;%d;%.1f;%d", archived.games, archived.victories, archived.distanceMeters, archived.bags))
        for (r in history) {
            append('\n')
            append(
                listOf(
                    r.timestampMs,
                    if (r.victory) 1 else 0,
                    r.durationMs,
                    String.format(Locale.ROOT, "%.1f", r.distanceMeters),
                    r.bags,
                    r.totalBags,
                    r.difficulty.name,
                    r.radiusMeters,
                    r.mode.name,
                    r.hits,
                    r.paceSecPerKm,
                ).joinToString(";")
            )
        }
    }

    companion object {
        const val MAX_RECORDS = 300

        /** Relit le format de [encode] (et les anciens formats à 8 et 10 champs) ; les lignes illisibles sont ignorées. */
        fun decode(text: String?): ScoreBoard {
            if (text.isNullOrBlank()) return ScoreBoard()
            var archived = Totals()
            val records = ArrayList<GameRecord>()
            for (line in text.lineSequence()) {
                val f = line.split(';')
                if (f.firstOrNull() == "#totals") {
                    runCatching { archived = Totals(f[1].toInt(), f[2].toInt(), f[3].toDouble(), f[4].toInt()) }
                    continue
                }
                if (f.size != 8 && f.size != 10 && f.size != 11) continue
                runCatching {
                    GameRecord(
                        timestampMs = f[0].toLong(),
                        victory = f[1] == "1",
                        durationMs = f[2].toLong(),
                        distanceMeters = f[3].toDouble(),
                        bags = f[4].toInt(),
                        totalBags = f[5].toInt(),
                        difficulty = Difficulty.valueOf(f[6]),
                        radiusMeters = f[7].toInt(),
                        mode = if (f.size >= 10) GameMode.valueOf(f[8]) else GameMode.CLASSIC,
                        hits = if (f.size >= 10) f[9].toInt() else 0,
                        paceSecPerKm = if (f.size >= 11) f[10].toInt() else 0,
                    )
                }.getOrNull()?.let { records += it }
            }
            return ScoreBoard(records, archived)
        }
    }
}
