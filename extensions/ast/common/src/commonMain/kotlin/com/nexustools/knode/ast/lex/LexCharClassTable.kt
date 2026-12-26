package com.nexustools.knode.ast.lex

import com.nexustools.knode.ast.model.AstException

/**
 * Immutable 256-entry Latin-1 bitmask table for fast branch-free character-class checks and scans.
 */
class LexCharClassTable internal constructor(
    private val masks: ByteArray
) {
    init {
        if (masks.size != 256) {
            throw AstException(
                "LexCharClassTable expects 256 entries, got ${masks.size}",
                code = "AST_INVALID_CHAR_CLASS_TABLE"
            )
        }
    }

    fun raw(): ByteArray = masks

    inline fun has(c: Int, mask: Int): Boolean =
        c in 0..255 && (raw()[c].toInt() and mask) != 0

    inline fun scanWhile(src: String, start: Int, end: Int, mask: Int): Int {
        var p = start
        val tbl = raw()
        while (p < end) {
            val c = src[p].code
            if (c >= 256 || (tbl[c].toInt() and mask) == 0) break
            p++
        }
        return p
    }

    /**
     * Mutable builder for constructing a [LexCharClassTable] from character sets and ranges.
     */
    class Builder {
        private val masks = IntArray(256)

        fun add(mask: Int, chars: String): Builder {
            validateMask(mask)
            for (i in 0 until chars.length) {
                val c = chars[i].code
                if (c >= 256) {
                    throw AstException(
                        "LexCharClassTable only supports Latin-1 code points (< 256), got $c",
                        code = "AST_INVALID_CHAR_CLASS_CODE"
                    )
                }
                masks[c] = masks[c] or mask
            }
            return this
        }

        fun add(mask: Int, range: CharRange): Builder {
            validateMask(mask)
            for (ch in range) {
                val c = ch.code
                if (c >= 256) {
                    throw AstException(
                        "LexCharClassTable only supports Latin-1 code points (< 256), got $c",
                        code = "AST_INVALID_CHAR_CLASS_CODE"
                    )
                }
                masks[c] = masks[c] or mask
            }
            return this
        }

        fun build(): LexCharClassTable {
            val out = ByteArray(256)
            for (i in 0 until 256) {
                out[i] = masks[i].toByte()
            }
            return LexCharClassTable(out)
        }

        private fun validateMask(mask: Int) {
            if (mask !in 1..255) {
                throw AstException(
                    "Char class mask must be in 1..255, got $mask",
                    code = "AST_INVALID_CHAR_MASK"
                )
            }
        }
    }
}
