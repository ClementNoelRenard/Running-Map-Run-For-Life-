package com.example.zombie_map.game

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Réseau de rues : nœuds = points des rues (carrefours et virages), arêtes = tronçons.
 *
 * Stockage compact en tableaux (format « CSR ») pour tenir des centaines de milliers de nœuds :
 * les voisins du nœud i sont `targets[offsets[i] until offsets[i + 1]]`.
 * Les rues sont parcourables dans les deux sens (les zombies ignorent les sens uniques).
 */
class RoadGraph(
    private val lats: DoubleArray,
    private val lons: DoubleArray,
    private val offsets: IntArray,
    private val targets: IntArray,
) {
    val size: Int get() = lats.size
    val edgeCount: Int get() = targets.size / 2

    private val lengths = FloatArray(targets.size)
    private val grid: SpatialGrid?

    init {
        require(lons.size == size && offsets.size == size + 1 && offsets[size] == targets.size) {
            "Graphe incohérent"
        }
        for (node in 0 until size) {
            for (e in offsets[node] until offsets[node + 1]) {
                lengths[e] = GeoMath.distanceMeters(position(node), position(targets[e])).toFloat()
            }
        }
        grid = if (size > 0) SpatialGrid(lats, lons) else null
    }

    fun position(node: Int) = LatLon(lats[node], lons[node])
    fun degree(node: Int) = offsets[node + 1] - offsets[node]
    fun neighbor(node: Int, k: Int) = targets[offsets[node] + k]
    fun edgeLength(node: Int, k: Int) = lengths[offsets[node] + k].toDouble()

    /** Nœud le plus proche de [point], ou -1 si le graphe est vide. */
    fun nearestNode(point: LatLon): Int = grid?.nearest(point) ?: -1

    /** Nœuds dont la distance à [center] est comprise entre [minMeters] et [maxMeters]. */
    fun nodesInRing(center: LatLon, minMeters: Double, maxMeters: Double): IntArray {
        val result = IntArrayBuilder()
        for (node in 0 until size) {
            val d = GeoMath.distanceMeters(center, position(node))
            if (d in minMeters..maxMeters) result.add(node)
        }
        return result.toArray()
    }

    // ------------------------------------------------------------------ Sauvegarde

    fun writeTo(out: DataOutputStream) {
        out.writeInt(size)
        out.writeInt(targets.size)
        for (i in 0 until size) {
            out.writeDouble(lats[i])
            out.writeDouble(lons[i])
        }
        for (o in offsets) out.writeInt(o)
        for (t in targets) out.writeInt(t)
    }

    companion object {
        fun readFrom(input: DataInputStream): RoadGraph {
            val n = input.readInt()
            val m = input.readInt()
            if (n < 0 || m < 0 || n > 5_000_000 || m > 50_000_000) throw IOException("Graphe corrompu")
            val lats = DoubleArray(n)
            val lons = DoubleArray(n)
            for (i in 0 until n) {
                lats[i] = input.readDouble()
                lons[i] = input.readDouble()
            }
            val offsets = IntArray(n + 1) { input.readInt() }
            val targets = IntArray(m) { input.readInt() }
            return RoadGraph(lats, lons, offsets, targets)
        }

        /**
         * Construit le graphe à partir de données OpenStreetMap brutes : nœuds (id, position) et
         * rues (suites d'id de nœuds). Seul le plus grand réseau connecté est conservé, pour
         * qu'aucun zombie ni sac ne se retrouve sur un bout de rue isolé.
         */
        fun build(nodeIds: LongArray, nodeLats: DoubleArray, nodeLons: DoubleArray, ways: List<LongArray>): RoadGraph {
            require(nodeLats.size == nodeIds.size && nodeLons.size == nodeIds.size)
            val n = nodeIds.size

            // Recherche d'un nœud par id (tri si besoin : Overpass les renvoie déjà triés)
            val sortedIds: LongArray
            val sortedToIndex: IntArray
            if (nodeIds.isSorted()) {
                sortedIds = nodeIds
                sortedToIndex = IntArray(n) { it }
            } else {
                val order = nodeIds.indices.sortedBy { nodeIds[it] }
                sortedIds = LongArray(n) { nodeIds[order[it]] }
                sortedToIndex = IntArray(n) { order[it] }
            }
            fun indexOf(id: Long): Int {
                val pos = sortedIds.binarySearch(id)
                return if (pos >= 0) sortedToIndex[pos] else -1
            }

            // Tronçons (dans les deux sens)
            val from = IntArrayBuilder()
            val to = IntArrayBuilder()
            for (way in ways) {
                for (k in 0 until way.size - 1) {
                    val a = indexOf(way[k])
                    val b = indexOf(way[k + 1])
                    if (a < 0 || b < 0 || a == b) continue
                    from.add(a); to.add(b)
                    from.add(b); to.add(a)
                }
            }

            // Plus grande composante connexe
            val unionFind = UnionFind(n)
            for (e in 0 until from.size) unionFind.union(from[e], to[e])
            val componentSize = IntArray(n)
            for (e in 0 until from.size) componentSize[unionFind.find(from[e])]++
            val bestRoot = componentSize.indices.maxByOrNull { componentSize[it] } ?: -1
            if (bestRoot < 0 || componentSize[bestRoot] == 0) {
                return RoadGraph(DoubleArray(0), DoubleArray(0), IntArray(1), IntArray(0))
            }

            // Renumérotation des nœuds conservés
            val newIndex = IntArray(n) { -1 }
            var kept = 0
            for (e in 0 until from.size) {
                val a = from[e]
                if (newIndex[a] < 0 && unionFind.find(a) == bestRoot) newIndex[a] = kept++
            }
            val lats = DoubleArray(kept)
            val lons = DoubleArray(kept)
            for (old in 0 until n) {
                val i = newIndex[old]
                if (i >= 0) {
                    lats[i] = nodeLats[old]
                    lons[i] = nodeLons[old]
                }
            }

            // Listes de voisins (CSR), sans doublons
            val degree = IntArray(kept)
            for (e in 0 until from.size) {
                val a = newIndex[from[e]]
                if (a >= 0) degree[a]++
            }
            val rawOffsets = IntArray(kept + 1)
            for (i in 0 until kept) rawOffsets[i + 1] = rawOffsets[i] + degree[i]
            val rawTargets = IntArray(rawOffsets[kept])
            val fill = rawOffsets.copyOf(kept)
            for (e in 0 until from.size) {
                val a = newIndex[from[e]]
                if (a >= 0) rawTargets[fill[a]++] = newIndex[to[e]]
            }
            val offsets = IntArray(kept + 1)
            val targets = IntArrayBuilder()
            for (i in 0 until kept) {
                java.util.Arrays.sort(rawTargets, rawOffsets[i], rawOffsets[i + 1])
                var previous = -1
                for (e in rawOffsets[i] until rawOffsets[i + 1]) {
                    val t = rawTargets[e]
                    if (t != previous) targets.add(t)
                    previous = t
                }
                offsets[i + 1] = targets.size
            }
            return RoadGraph(lats, lons, offsets, targets.toArray())
        }

        private fun LongArray.isSorted(): Boolean {
            for (i in 1 until size) if (this[i] < this[i - 1]) return false
            return true
        }
    }
}

/** Index spatial en grille (cases de ~100 m) pour trouver vite le nœud le plus proche d'un point. */
private class SpatialGrid(private val lats: DoubleArray, private val lons: DoubleArray) {
    private val minLat = lats.min()
    private val minLon = lons.min()
    private val cellMeters: Double
    private val cellLat: Double
    private val cellLon: Double
    private val rows: Int
    private val cols: Int
    private val cellStart: IntArray
    private val cellNodes: IntArray

    init {
        val refLat = (minLat + lats.max()) / 2
        val metersPerDegLon = GeoMath.METERS_PER_DEGREE_LAT * cos(Math.toRadians(refLat))
        val heightM = (lats.max() - minLat) * GeoMath.METERS_PER_DEGREE_LAT
        val widthM = (lons.max() - minLon) * metersPerDegLon
        // Cases de 100 m, agrandies si la zone est immense (au plus ~1 million de cases)
        var cell = 100.0
        while ((heightM / cell + 1) * (widthM / cell + 1) > 1_000_000) cell *= 2
        cellMeters = cell
        cellLat = cell / GeoMath.METERS_PER_DEGREE_LAT
        cellLon = cell / metersPerDegLon
        rows = (heightM / cell).toInt() + 1
        cols = (widthM / cell).toInt() + 1

        val counts = IntArray(rows * cols + 1)
        for (i in lats.indices) counts[cellOf(rowOf(lats[i]), colOf(lons[i])) + 1]++
        for (c in 1 until counts.size) counts[c] += counts[c - 1]
        cellStart = counts
        cellNodes = IntArray(lats.size)
        val fill = cellStart.copyOf(rows * cols)
        for (i in lats.indices) cellNodes[fill[cellOf(rowOf(lats[i]), colOf(lons[i]))]++] = i
    }

    private fun rowOf(lat: Double) = floor((lat - minLat) / cellLat).toInt().coerceIn(0, rows - 1)
    private fun colOf(lon: Double) = floor((lon - minLon) / cellLon).toInt().coerceIn(0, cols - 1)
    private fun cellOf(row: Int, col: Int) = row * cols + col

    fun nearest(point: LatLon): Int {
        val r0 = rowOf(point.lat)
        val c0 = colOf(point.lon)
        var best = -1
        var bestDist = Double.MAX_VALUE
        val maxRing = max(rows, cols)
        for (ring in 0..maxRing) {
            // Les cases de cet anneau sont toutes à plus de (ring - 1) cases du point
            if (best >= 0 && (ring - 1) * cellMeters * 0.9 > bestDist) break
            for (r in max(0, r0 - ring)..min(rows - 1, r0 + ring)) {
                val onEdgeRow = r == r0 - ring || r == r0 + ring
                var c = max(0, c0 - ring)
                val cEnd = min(cols - 1, c0 + ring)
                while (c <= cEnd) {
                    if (onEdgeRow || c == c0 - ring || c == c0 + ring) {
                        val cell = cellOf(r, c)
                        for (k in cellStart[cell] until cellStart[cell + 1]) {
                            val node = cellNodes[k]
                            val d = GeoMath.distanceMeters(point, LatLon(lats[node], lons[node]))
                            if (d < bestDist) {
                                bestDist = d
                                best = node
                            }
                        }
                        c++
                    } else {
                        c = c0 + ring // saute l'intérieur déjà exploré
                    }
                }
            }
        }
        return best
    }
}

private class UnionFind(n: Int) {
    private val parent = IntArray(n) { it }

    fun find(x: Int): Int {
        var root = x
        while (parent[root] != root) root = parent[root]
        var cur = x
        while (parent[cur] != root) {
            val next = parent[cur]
            parent[cur] = root
            cur = next
        }
        return root
    }

    fun union(a: Int, b: Int) {
        val ra = find(a)
        val rb = find(b)
        if (ra != rb) parent[ra] = rb
    }
}

/** Liste d'entiers extensible sans « boxing ». */
internal class IntArrayBuilder(capacity: Int = 16) {
    private var data = IntArray(max(1, capacity))
    var size = 0
        private set

    fun add(value: Int) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
    }

    operator fun get(index: Int) = data[index]
    fun toArray(): IntArray = data.copyOf(size)
}
