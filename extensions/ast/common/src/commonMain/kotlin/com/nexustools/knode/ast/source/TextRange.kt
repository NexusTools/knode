package com.nexustools.knode.ast.source

import com.nexustools.knode.ast.model.AstException
import kotlin.jvm.JvmInline

/**
 * Zero-allocation half-open `[start, end)` character range packed into a single 64-bit `Long`.
 */
@JvmInline
value class TextRange(val packed: Long) {
    val start: Int
        get() = (packed ushr 32).toInt()

    val end: Int
        get() = packed.toInt()

    val length: Int
        get() = end - start

    val isEmpty: Boolean
        get() = start >= end

    fun merge(other: TextRange): TextRange =
        of(minOf(start, other.start), maxOf(end, other.end))

    operator fun contains(offset: Int): Boolean =
        offset >= start && offset < end

    fun slice(text: String): String {
        val s = start
        val e = end
        if (s < 0 || e > text.length || s > e) {
            throw AstException(
                "TextRange($s, $e) out of bounds for text length ${text.length}",
                code = "AST_RANGE_OUT_OF_BOUNDS"
            )
        }
        return text.substring(s, e)
    }

    override fun toString(): String = "$start..$end"

    companion object {
        val EMPTY: TextRange = of(0, 0)

        fun of(start: Int, end: Int): TextRange {
            if (start < 0 || end < start) {
                throw AstException(
                    "Invalid TextRange(start=$start, end=$end)",
                    code = "AST_INVALID_RANGE"
                )
            }
            return TextRange((start.toLong() shl 32) or (end.toLong() and 0xFFFF_FFFFL))
        }
    }
}
