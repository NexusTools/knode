package com.nexustools.knode.js

/**
 * Fixed-size open-addressed cache for unescaped JSON object keys, avoiding repeated substring
 * allocations across homogeneous object arrays.
 */
internal class JsonKeyCache {
    private val entries = arrayOfNulls<String>(CAPACITY)
    private val hashes = IntArray(CAPACITY)

    fun getOrPut(text: String, start: Int, len: Int, hash: Int): String {
        val mixed = hash xor (hash ushr 16)
        var idx = mixed and MASK
        for (probe in 0 until MAX_PROBES) {
            val existing = entries[idx]
            if (existing == null) {
                val created = text.substring(start, start + len)
                entries[idx] = created
                hashes[idx] = hash
                return created
            }
            if (hashes[idx] == hash &&
                existing.length == len &&
                existing.regionMatches(0, text, start, len, ignoreCase = false)
            ) {
                return existing
            }
            idx = (idx + 1) and MASK
        }
        val created = text.substring(start, start + len)
        val evictIdx = mixed and MASK
        entries[evictIdx] = created
        hashes[evictIdx] = hash
        return created
    }

    companion object {
        const val MAX_CACHED_KEY_LENGTH = 32
        private const val CAPACITY = 512
        private const val MASK = CAPACITY - 1
        private const val MAX_PROBES = 4
    }
}
