package com.example.zombie_map.roads

import com.example.zombie_map.game.GeoMath
import com.example.zombie_map.game.LatLon
import com.example.zombie_map.game.RoadGraph
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * Cache disque des plans de rues déjà téléchargés (une zone circulaire par fichier).
 * C'est ce qui permet de rejouer hors ligne autour d'un endroit déjà visité.
 */
class RoadGraphStore(
    private val dir: File,
    private val maxAreas: Int = 5,
    private val maxAgeMs: Long = 60L * 24 * 3600 * 1000, // les rues changent peu : 60 jours
) {

    private class Header(val center: LatLon, val radiusMeters: Double, val savedAtMs: Long)

    /** Plan couvrant entièrement le cercle demandé, ou null. */
    fun find(center: LatLon, radiusMeters: Double, nowMs: Long): RoadGraph? {
        for (file in areaFiles()) {
            val header = runCatching { readHeader(file) }.getOrNull() ?: continue
            if (nowMs - header.savedAtMs > maxAgeMs) continue
            if (GeoMath.distanceMeters(header.center, center) + radiusMeters > header.radiusMeters) continue
            return runCatching { readGraph(file) }.getOrNull() ?: continue
        }
        return null
    }

    fun save(graph: RoadGraph, center: LatLon, radiusMeters: Double, nowMs: Long) {
        dir.mkdirs()
        val target = File(dir, "area_$nowMs$EXTENSION")
        val temp = File(dir, target.name + ".tmp")
        DataOutputStream(BufferedOutputStream(FileOutputStream(temp))).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(VERSION)
            out.writeDouble(center.lat)
            out.writeDouble(center.lon)
            out.writeDouble(radiusMeters)
            out.writeLong(nowMs)
            graph.writeTo(out)
        }
        if (!temp.renameTo(target)) {
            temp.delete()
            throw IOException("Impossible d'enregistrer le plan des rues")
        }
        // On ne garde que les zones les plus récentes
        areaFiles().drop(maxAreas).forEach { it.delete() }
    }

    /** Fichiers de zones, du plus récent au plus ancien. */
    private fun areaFiles(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(EXTENSION) }
            ?.sortedByDescending { it.name.removePrefix("area_").removeSuffix(EXTENSION).toLongOrNull() ?: 0L }
            .orEmpty()

    private fun open(file: File) = DataInputStream(BufferedInputStream(FileInputStream(file)))

    private fun readHeader(input: DataInputStream): Header {
        if (input.readInt() != MAGIC || input.readInt() != VERSION) throw IOException("Format inconnu")
        return Header(LatLon(input.readDouble(), input.readDouble()), input.readDouble(), input.readLong())
    }

    private fun readHeader(file: File): Header = open(file).use { readHeader(it) }

    private fun readGraph(file: File): RoadGraph = open(file).use { input ->
        readHeader(input)
        RoadGraph.readFrom(input)
    }

    private companion object {
        const val MAGIC = 0x524D5247 // « RMRG »
        /** 2 : voies privées, allées et parkings exclus (les anciens plans sont retéléchargés). */
        const val VERSION = 2
        const val EXTENSION = ".roads"
    }
}
