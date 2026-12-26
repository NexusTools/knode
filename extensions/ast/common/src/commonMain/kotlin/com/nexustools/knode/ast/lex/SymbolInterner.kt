package com.nexustools.knode.ast.lex

import com.nexustools.knode.ast.model.AstException

/**
 * Open-addressed FNV-1a string interner returning canonical [String] instances from `(source, start, end)`
 * slices without allocating substrings on cache hits.
 */
class SymbolInterner(initialCapacity: Int = 256) {
    private var tableSize: Int
    private var keys: Array<String?>
    private var hashes: IntArray
    private var resizeThreshold: Int

    var size: Int = 0
        private set

    init {
        var cap = 16
        val target = initialCapacity.coerceAtLeast(16)
        while (cap < target) {
            cap = cap shl 1
        }
        tableSize = cap
        keys = arrayOfNulls(cap)
        hashes = IntArray(cap)
        resizeThreshold = (cap * 3) ushr 2
    }

    fun intern(text: String): String = internInternal(text, 0, text.length, wholeString = true)

    fun intern(source: String, start: Int, end: Int): String =
        internInternal(source, start, end, wholeString = start == 0 && end == source.length)

    fun clear() {
        keys.fill(null)
        hashes.fill(0)
        size = 0
    }

    private fun internInternal(source: String, start: Int, end: Int, wholeString: Boolean): String {
        if (start < 0 || end > source.length || start > end) {
            throw AstException(
                "SymbolInterner range ($start, $end) out of bounds 0..${source.length}",
                code = "AST_RANGE_OUT_OF_BOUNDS"
            )
        }
        val hash = fnv1a(source, start, end)
        val mask = tableSize - 1
        var slot = hash and mask
        val len = end - start
        while (true) {
            val existing = keys[slot]
            if (existing == null) {
                val created = if (wholeString) source else source.substring(start, end)
                keys[slot] = created
                hashes[slot] = hash
                size++
                if (size >= resizeThreshold) {
                    rehash()
                }
                return created
            }
            if (hashes[slot] == hash && existing.length == len && regionEquals(existing, source, start, len)) {
                return existing
            }
            slot = (slot + 1) and mask
        }
    }

    private fun rehash() {
        val oldKeys = keys
        val oldHashes = hashes
        val newCap = tableSize shl 1
        val newKeys = arrayOfNulls<String>(newCap)
        val newHashes = IntArray(newCap)
        val mask = newCap - 1
        for (i in oldKeys.indices) {
            val k = oldKeys[i] ?: continue
            val h = oldHashes[i]
            var slot = h and mask
            while (newKeys[slot] != null) {
                slot = (slot + 1) and mask
            }
            newKeys[slot] = k
            newHashes[slot] = h
        }
        tableSize = newCap
        keys = newKeys
        hashes = newHashes
        resizeThreshold = (newCap * 3) ushr 2
    }

    private fun fnv1a(source: String, start: Int, end: Int): Int {
        var h = FNV1A_OFFSET_BASIS
        for (i in start until end) {
            h = (h xor source[i].code) * FNV1A_PRIME
        }
        return h
    }

    private fun regionEquals(a: String, b: String, bStart: Int, len: Int): Boolean {
        for (i in 0 until len) {
            if (a[i] != b[bStart + i]) return false
        }
        return true
    }

    private companion object {
        const val FNV1A_OFFSET_BASIS: Int = -2128831035
        const val FNV1A_PRIME: Int = 16777619
    }
}
