package com.example.zombie_map.game

/**
 * « Champ de poursuite » : plus courts chemins de chaque nœud du réseau vers une racine (le point
 * de rue le plus proche du joueur), calculés une seule fois pour toute la horde (Dijkstra).
 *
 * Chaque zombie n'a plus qu'à suivre [nextTowardRoot] de carrefour en carrefour. Le calcul est
 * limité à [maxDistanceMeters] de chemin pour rester rapide sur un grand réseau.
 */
class FlowField(private val graph: RoadGraph, private val maxDistanceMeters: Double) {

    private val distance = DoubleArray(graph.size) { Double.POSITIVE_INFINITY }
    private val next = IntArray(graph.size) { -1 }
    private var touchedList = IntArray(0)
    private val heap = NodeHeap()

    var root = -1
        private set

    fun compute(root: Int) {
        for (node in touchedList) {
            distance[node] = Double.POSITIVE_INFINITY
            next[node] = -1
        }
        this.root = root
        if (root < 0 || root >= graph.size) {
            touchedList = IntArray(0)
            return
        }

        val visited = IntArrayBuilder(256)
        distance[root] = 0.0
        visited.add(root)
        heap.clear()
        heap.push(root, 0.0)
        while (heap.isNotEmpty()) {
            val d = heap.minKey()
            val u = heap.pop()
            if (d > distance[u]) continue // entrée périmée
            for (k in 0 until graph.degree(u)) {
                val v = graph.neighbor(u, k)
                val candidate = d + graph.edgeLength(u, k)
                if (candidate < distance[v] && candidate <= maxDistanceMeters) {
                    if (distance[v] == Double.POSITIVE_INFINITY) visited.add(v)
                    distance[v] = candidate
                    next[v] = u
                    heap.push(v, candidate)
                }
            }
        }
        touchedList = visited.toArray()
    }

    /** Distance par les rues jusqu'à la racine (infini si hors de portée). */
    fun distanceToRoot(node: Int): Double = if (node in 0 until graph.size) distance[node] else Double.POSITIVE_INFINITY

    /** Prochain nœud vers la racine ; -1 si [node] est la racine ou hors de portée. */
    fun nextTowardRoot(node: Int): Int = if (node in 0 until graph.size) next[node] else -1

    fun isReachable(node: Int) = distanceToRoot(node) < Double.POSITIVE_INFINITY

    /** Tous les nœuds atteints depuis la racine (dans la limite de distance). */
    fun reachedNodes(): IntArray = touchedList
}

/** Tas binaire (min) de nœuds indexés par distance, sans allocation par élément. */
internal class NodeHeap {
    private var keys = DoubleArray(256)
    private var nodes = IntArray(256)
    private var size = 0

    fun isNotEmpty() = size > 0
    fun clear() {
        size = 0
    }

    fun minKey() = keys[0]

    fun push(node: Int, key: Double) {
        if (size == keys.size) {
            keys = keys.copyOf(size * 2)
            nodes = nodes.copyOf(size * 2)
        }
        var i = size++
        while (i > 0) {
            val parent = (i - 1) / 2
            if (keys[parent] <= key) break
            keys[i] = keys[parent]
            nodes[i] = nodes[parent]
            i = parent
        }
        keys[i] = key
        nodes[i] = node
    }

    fun pop(): Int {
        val top = nodes[0]
        size--
        if (size > 0) {
            val key = keys[size]
            val node = nodes[size]
            var i = 0
            while (true) {
                val left = 2 * i + 1
                if (left >= size) break
                val right = left + 1
                val child = if (right < size && keys[right] < keys[left]) right else left
                if (keys[child] >= key) break
                keys[i] = keys[child]
                nodes[i] = nodes[child]
                i = child
            }
            keys[i] = key
            nodes[i] = node
        }
        return top
    }
}
