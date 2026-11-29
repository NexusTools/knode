package com.nexustools.knode.htmlparser

/**
 * Compact flat-array prefix trie for O(entityLength) incremental and batch lookup
 * of WHATWG HTML5 and XML named character references.
 */
internal class HtmlEntityTrie private constructor(
    private val edgeStart: IntArray,
    private val edgeEnd: IntArray,
    private val edgeChars: CharArray,
    private val edgeTargets: IntArray,
    private val nodeValues: Array<String?>
) {
    fun step(nodeId: Int, ch: Char): Int {
        var lo = edgeStart[nodeId]
        var hi = edgeEnd[nodeId] - 1
        if (lo > hi) return -1
        if (hi - lo <= 6) {
            for (i in lo..hi) {
                val ec = edgeChars[i]
                if (ec == ch) return edgeTargets[i]
                if (ec > ch) return -1
            }
            return -1
        }
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val ec = edgeChars[mid]
            when {
                ec < ch -> lo = mid + 1
                ec > ch -> hi = mid - 1
                else -> return edgeTargets[mid]
            }
        }
        return -1
    }

    fun valueAt(nodeId: Int): String? = nodeValues[nodeId]

    internal class Builder {
        private class MutableNode {
            var value: String? = null
            val edges = mutableListOf<Pair<Char, Int>>()
        }

        private val nodes = mutableListOf<MutableNode>().apply {
            add(MutableNode())
        }

        fun insert(key: String, value: String) {
            var current = 0
            for (i in 0 until key.length) {
                val ch = key[i]
                val edges = nodes[current].edges
                var found = -1
                for (j in 0 until edges.size) {
                    if (edges[j].first == ch) {
                        found = edges[j].second
                        break
                    }
                }
                if (found < 0) {
                    val nextId = nodes.size
                    nodes.add(MutableNode())
                    edges.add(ch to nextId)
                    current = nextId
                } else {
                    current = found
                }
            }
            nodes[current].value = value
        }

        fun build(): HtmlEntityTrie {
            val count = nodes.size
            val edgeStart = IntArray(count)
            val edgeEnd = IntArray(count)
            val nodeValues = Array<String?>(count) { i -> nodes[i].value }
            var totalEdges = 0
            for (i in 0 until count) {
                totalEdges += nodes[i].edges.size
            }
            val edgeChars = CharArray(totalEdges)
            val edgeTargets = IntArray(totalEdges)
            var offset = 0
            for (i in 0 until count) {
                val edges = nodes[i].edges
                edges.sortBy { it.first }
                edgeStart[i] = offset
                for (j in 0 until edges.size) {
                    edgeChars[offset] = edges[j].first
                    edgeTargets[offset] = edges[j].second
                    offset++
                }
                edgeEnd[i] = offset
            }
            return HtmlEntityTrie(edgeStart, edgeEnd, edgeChars, edgeTargets, nodeValues)
        }
    }
}
