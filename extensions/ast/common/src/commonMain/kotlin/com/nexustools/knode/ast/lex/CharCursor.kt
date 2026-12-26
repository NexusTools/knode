package com.nexustools.knode.ast.lex

import com.nexustools.knode.ast.model.AstException

/**
 * Primitive character cursor with a 128-byte ASCII bitmask LUT and strided budget checking.
 */
class CharCursor(
    val text: String,
    private val budgetCheck: (() -> Unit)? = null
) {
    var pos: Int = 0
    val length: Int = text.length
    private var ops: Int = 0

    val isEof: Boolean
        get() = pos >= length

    val remaining: Int
        get() = if (pos < length) length - pos else 0

    fun peek(): Char =
        if (pos < length) text[pos] else '\u0000'

    fun peekAt(delta: Int): Char {
        val idx = pos + delta
        return if (idx >= 0 && idx < length) text[idx] else '\u0000'
    }

    fun peekCode(delta: Int = 0): Int {
        val idx = pos + delta
        return if (idx >= 0 && idx < length) text[idx].code else -1
    }

    fun advance(): Char {
        checkBudget()
        return if (pos < length) text[pos++] else '\u0000'
    }

    fun advance(count: Int) {
        if (count < 0) {
            throw AstException("Cannot advance negative count: $count", code = "AST_INVALID_CURSOR_ADVANCE")
        }
        val next = pos + count
        pos = if (next > length || next < 0) length else next
        checkBudget()
    }

    fun regionMatches(
        offset: Int,
        other: String,
        otherOffset: Int = 0,
        count: Int = other.length,
        ignoreCase: Boolean = false
    ): Boolean {
        if (offset < 0 || otherOffset < 0 || count < 0) return false
        if (offset + count > length || otherOffset + count > other.length) return false
        return text.regionMatches(offset, other, otherOffset, count, ignoreCase)
    }

    fun startsWithAt(
        prefix: String,
        offset: Int = pos,
        ignoreCase: Boolean = false
    ): Boolean = regionMatches(offset, prefix, 0, prefix.length, ignoreCase)

    fun scanWhileMask(mask: Int): Int {
        val start = pos
        var p = pos
        val len = length
        val src = text
        val lut = ASCII_MASKS
        while (p < len) {
            val code = src[p].code
            if (code >= 128 || (lut[code].toInt() and 0xFF and mask) == 0) {
                break
            }
            p++
        }
        pos = p
        checkBudget()
        return p - start
    }

    fun slice(start: Int, end: Int): String {
        if (start < 0 || end > length || start > end) {
            throw AstException(
                "CharCursor.slice($start, $end) out of bounds 0..$length",
                code = "AST_RANGE_OUT_OF_BOUNDS"
            )
        }
        return text.substring(start, end)
    }

    fun checkBudget() {
        val check = budgetCheck ?: return
        if ((++ops and 0xFF) == 0) {
            check.invoke()
        }
    }

    fun reset(newPos: Int = 0) {
        if (newPos < 0 || newPos > length) {
            throw AstException(
                "CharCursor.reset($newPos) out of bounds 0..$length",
                code = "AST_OFFSET_OUT_OF_BOUNDS"
            )
        }
        pos = newPos
    }

    companion object {
        const val MASK_DIGIT: Int = 0x01
        const val MASK_HEX: Int = 0x02
        const val MASK_OCT: Int = 0x04
        const val MASK_BIN: Int = 0x08
        const val MASK_IDENT_START: Int = 0x10
        const val MASK_IDENT_PART: Int = 0x20
        const val MASK_WS: Int = 0x40
        const val MASK_NEWLINE: Int = 0x80

        private val ASCII_MASKS: ByteArray = ByteArray(128).apply {
            for (c in '0'..'9') {
                this[c.code] = (this[c.code].toInt() or MASK_DIGIT or MASK_HEX or MASK_IDENT_PART).toByte()
            }
            for (c in '0'..'7') {
                this[c.code] = (this[c.code].toInt() or MASK_OCT).toByte()
            }
            this['0'.code] = (this['0'.code].toInt() or MASK_BIN).toByte()
            this['1'.code] = (this['1'.code].toInt() or MASK_BIN).toByte()
            for (c in 'a'..'f') {
                this[c.code] = (this[c.code].toInt() or MASK_HEX).toByte()
            }
            for (c in 'A'..'F') {
                this[c.code] = (this[c.code].toInt() or MASK_HEX).toByte()
            }
            for (c in 'a'..'z') {
                this[c.code] = (this[c.code].toInt() or MASK_IDENT_START or MASK_IDENT_PART).toByte()
            }
            for (c in 'A'..'Z') {
                this[c.code] = (this[c.code].toInt() or MASK_IDENT_START or MASK_IDENT_PART).toByte()
            }
            this['_'.code] = (this['_'.code].toInt() or MASK_IDENT_START or MASK_IDENT_PART).toByte()
            this[' '.code] = (this[' '.code].toInt() or MASK_WS).toByte()
            this['\t'.code] = (this['\t'.code].toInt() or MASK_WS).toByte()
            this['\u000B'.code] = (this['\u000B'.code].toInt() or MASK_WS).toByte()
            this['\u000C'.code] = (this['\u000C'.code].toInt() or MASK_WS).toByte()
            this['\n'.code] = (this['\n'.code].toInt() or MASK_NEWLINE).toByte()
            this['\r'.code] = (this['\r'.code].toInt() or MASK_NEWLINE).toByte()
        }

        fun matchesMask(c: Char, mask: Int): Boolean {
            val code = c.code
            return code < 128 && (ASCII_MASKS[code].toInt() and 0xFF and mask) != 0
        }
    }
}
