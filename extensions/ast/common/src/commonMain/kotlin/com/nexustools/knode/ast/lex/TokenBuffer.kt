package com.nexustools.knode.ast.lex

import com.nexustools.knode.ast.model.AstException
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

/**
 * Structure-of-Arrays primitive token buffer storing token spans, kinds, and flags
 * with zero per-token object allocations.
 */
class TokenBuffer private constructor(
    private var kinds: IntArray,
    private var starts: IntArray,
    private var ends: IntArray,
    private var flags: IntArray,
    initialSize: Int
) {
    private var capacity: Int = kinds.size
    private var decodedTexts: Array<String?>? = null

    var size: Int = initialSize
        private set

    constructor(initialCapacity: Int = 64) : this(
        kinds = IntArray(initialCapacity.coerceAtLeast(16)),
        starts = IntArray(initialCapacity.coerceAtLeast(16)),
        ends = IntArray(initialCapacity.coerceAtLeast(16)),
        flags = IntArray(initialCapacity.coerceAtLeast(16)),
        initialSize = 0
    )

    fun rawKinds(): IntArray = kinds

    fun rawStarts(): IntArray = starts

    fun rawEnds(): IntArray = ends

    fun rawFlags(): IntArray = flags

    fun ensureCapacity(minCapacity: Int) {
        if (minCapacity <= capacity) return
        var newCap = capacity.coerceAtLeast(16)
        while (newCap < minCapacity) {
            newCap = newCap shl 1
        }
        kinds = kinds.copyOf(newCap)
        starts = starts.copyOf(newCap)
        ends = ends.copyOf(newCap)
        flags = flags.copyOf(newCap)
        decodedTexts = decodedTexts?.copyOf(newCap)
        capacity = newCap
    }

    fun append(kind: Int, start: Int, end: Int, tokenFlags: Int = 0): Int {
        if (start < 0 || end < start) {
            throw AstException(
                "Invalid token span ($start, $end)",
                code = "AST_INVALID_RANGE"
            )
        }
        val idx = size
        ensureCapacity(idx + 1)
        kinds[idx] = kind
        starts[idx] = start
        ends[idx] = end
        flags[idx] = tokenFlags
        size = idx + 1
        return idx
    }

    fun kindAt(index: Int): Int {
        checkIndex(index)
        return kinds[index]
    }

    fun startAt(index: Int): Int {
        checkIndex(index)
        return starts[index]
    }

    fun endAt(index: Int): Int {
        checkIndex(index)
        return ends[index]
    }

    fun rangeAt(index: Int): TextRange {
        checkIndex(index)
        return TextRange.of(starts[index], ends[index])
    }

    fun flagsAt(index: Int): Int {
        checkIndex(index)
        return flags[index]
    }

    fun sliceAt(index: Int, doc: SourceDocument): String =
        sliceAt(index, doc.text)

    fun sliceAt(index: Int, text: String): String {
        checkIndex(index)
        val s = starts[index]
        val e = ends[index]
        if (s < 0 || e > text.length || s > e) {
            throw AstException(
                "Token range ($s, $e) out of bounds for text length ${text.length}",
                code = "AST_RANGE_OUT_OF_BOUNDS"
            )
        }
        return text.substring(s, e)
    }

    fun decodedTextAt(index: Int): String? {
        checkIndex(index)
        return decodedTexts?.get(index)
    }

    fun putDecodedText(index: Int, text: String?) {
        checkIndex(index)
        var arr = decodedTexts
        if (arr == null) {
            if (text == null) return
            arr = arrayOfNulls(capacity)
            decodedTexts = arr
        }
        arr[index] = text
    }

    fun clear() {
        decodedTexts?.fill(null, 0, size)
        size = 0
    }

    private fun checkIndex(index: Int) {
        if (index < 0 || index >= size) {
            throw AstException(
                "Token index $index out of bounds 0..${size - 1}",
                code = "AST_TOKEN_INDEX_OUT_OF_BOUNDS"
            )
        }
    }

    companion object {
        fun wrapRawArrays(
            kinds: IntArray,
            starts: IntArray,
            ends: IntArray,
            flags: IntArray,
            size: Int
        ): TokenBuffer {
            if (size < 0 || kinds.size < size || starts.size < size || ends.size < size || flags.size < size) {
                throw AstException(
                    "Invalid raw token arrays for size $size",
                    code = "AST_INVALID_TOKEN_BUFFER"
                )
            }
            return TokenBuffer(kinds, starts, ends, flags, size)
        }
    }
}
