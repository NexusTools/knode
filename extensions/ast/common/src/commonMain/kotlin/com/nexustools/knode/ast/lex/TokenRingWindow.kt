package com.nexustools.knode.ast.lex

import com.nexustools.knode.ast.model.AstException
import com.nexustools.knode.ast.source.TextRange

/**
 * Fixed-capacity power-of-2 Structure-of-Arrays lookahead ring window pulling lazily from [source].
 */
class TokenRingWindow(
    private val source: TokenPullSource,
    val capacity: Int = 8,
    val eofKind: Int = -1
) {
    private val mask: Int
    private val kinds: IntArray
    private val starts: IntArray
    private val ends: IntArray
    private val flags: IntArray
    private val decoded: Array<String?>
    private var head: Int = 0
    private var count: Int = 0
    private var eofReached: Boolean = false

    init {
        if (capacity <= 0 || (capacity and (capacity - 1)) != 0) {
            throw AstException(
                "TokenRingWindow capacity must be a positive power of 2, got $capacity",
                code = "AST_INVALID_WINDOW_CAPACITY"
            )
        }
        mask = capacity - 1
        kinds = IntArray(capacity)
        starts = IntArray(capacity)
        ends = IntArray(capacity)
        flags = IntArray(capacity)
        decoded = arrayOfNulls(capacity)
    }

    val bufferedCount: Int
        get() = count

    fun pushToken(
        kind: Int,
        start: Int,
        end: Int,
        tokenFlags: Int = 0,
        decodedText: String? = null
    ) {
        if (count >= capacity) {
            throw AstException(
                "TokenRingWindow capacity ($capacity) exceeded",
                code = "AST_WINDOW_OVERFLOW"
            )
        }
        if (start < 0 || end < start) {
            throw AstException(
                "Invalid token span ($start, $end)",
                code = "AST_INVALID_RANGE"
            )
        }
        val slot = (head + count) and mask
        kinds[slot] = kind
        starts[slot] = start
        ends[slot] = end
        flags[slot] = tokenFlags
        decoded[slot] = decodedText
        count++
    }

    fun peekKind(k: Int = 0): Int {
        ensureLookahead(k)
        return if (k < count) kinds[(head + k) and mask] else eofKind
    }

    fun peekStart(k: Int = 0): Int {
        ensureLookahead(k)
        return if (k < count) starts[(head + k) and mask] else 0
    }

    fun peekEnd(k: Int = 0): Int {
        ensureLookahead(k)
        return if (k < count) ends[(head + k) and mask] else 0
    }

    fun peekRange(k: Int = 0): TextRange {
        ensureLookahead(k)
        if (k >= count) return TextRange.EMPTY
        val slot = (head + k) and mask
        return TextRange.of(starts[slot], ends[slot])
    }

    fun peekFlags(k: Int = 0): Int {
        ensureLookahead(k)
        return if (k < count) flags[(head + k) and mask] else 0
    }

    fun peekDecoded(k: Int = 0): String? {
        ensureLookahead(k)
        return if (k < count) decoded[(head + k) and mask] else null
    }

    fun consume() {
        ensureLookahead(0)
        if (count > 0) {
            decoded[head] = null
            head = (head + 1) and mask
            count--
        }
    }

    fun reset() {
        decoded.fill(null)
        head = 0
        count = 0
        eofReached = false
    }

    private fun ensureLookahead(k: Int) {
        if (k < 0 || k >= capacity) {
            throw AstException(
                "Lookahead index $k out of bounds 0..${capacity - 1}",
                code = "AST_LOOKAHEAD_OUT_OF_RANGE"
            )
        }
        while (count <= k && !eofReached) {
            val before = count
            val pulled = source.pullNext(this)
            if (!pulled || count == before) {
                eofReached = true
                break
            }
        }
    }
}
