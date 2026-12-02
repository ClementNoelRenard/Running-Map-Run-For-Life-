package com.example.zombie_map

import android.content.Context
import androidx.core.content.edit
import com.example.zombie_map.game.Badge
import com.example.zombie_map.game.ScoreBoard

/** Sauvegarde locale du tableau des scores et des badges (préférences de l'appli, sauvegardées par Android). */
class ScoreRepository(context: Context) {

    private val prefs = context.getSharedPreferences("scores", Context.MODE_PRIVATE)

    fun load(): ScoreBoard = ScoreBoard.decode(prefs.getString(KEY, null))

    fun save(board: ScoreBoard) {
        prefs.edit { putString(KEY, board.encode()) }
    }

    /** Badges déjà obtenus : une fois débloqué, un badge le reste pour toujours. */
    fun loadBadges(): Set<Badge> =
        prefs.getStringSet(KEY_BADGES, emptySet()).orEmpty()
            .mapNotNull { name -> Badge.entries.firstOrNull { it.name == name } }
            .toSet()

    fun saveBadges(badges: Set<Badge>) {
        prefs.edit { putStringSet(KEY_BADGES, badges.map { it.name }.toSet()) }
    }

    private companion object {
        const val KEY = "records_v1"
        const val KEY_BADGES = "badges_v1"
    }
}
