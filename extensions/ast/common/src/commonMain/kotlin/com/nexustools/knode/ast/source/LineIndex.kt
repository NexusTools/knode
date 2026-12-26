package com.nexustools.knode.ast.source

import com.nexustools.knode.ast.model.AstException

/**
 * Compact `IntArray`-backed line-start index supporting `\n`, `\r\n`, and `\r` line endings
 * with `O(log L)` binary-search position lookups.
 */
class LineIndex(text: String) {
    val textLength: Int = text.length
    internal val lineStarts: IntArray
    private val lineEnds: IntArray
    val lineCount: Int

    init {
        val len = text.length
        var cap = (len / 32).coerceAtLeast(16)
        var starts = IntArray(cap)
        var ends = IntArray(cap)
        var count = 0
        var lineStart = 0
        var i = 0
        while (i < len) {
            val c = text[i]
            if (c == '\n' || c == '\r') {
                if (count == cap) {
                    cap = cap shl 1
                    starts = starts.copyOf(cap)
                    ends = ends.copyOf(cap)
                }
                starts[count] = lineStart
                ends[count] = i
                count++
                if (c == '\r' && i + 1 < len && text[i + 1] == '\n') {
                    i += 2
                } else {
                    i += 1
                }
                lineStart = i
            } else {
                i++
            }
        }
        if (count == cap) {
            cap = cap + 1
            starts = starts.copyOf(cap)
            ends = ends.copyOf(cap)
        }
        starts[count] = lineStart
        ends[count] = len
        count++

        lineStarts = starts.copyOf(count)
        lineEnds = ends.copyOf(count)
        lineCount = count
    }

    fun lineStart(lineIndex: Int): Int {
        checkLineIndex(lineIndex)
        return lineStarts[lineIndex]
    }

    fun lineEnd(lineIndex: Int): Int {
        checkLineIndex(lineIndex)
        return lineEnds[lineIndex]
    }

    fun lineRange(lineIndex: Int): TextRange {
        checkLineIndex(lineIndex)
        return TextRange.of(lineStarts[lineIndex], lineEnds[lineIndex])
    }

    fun lineIndexAt(offset: Int): Int {
        checkOffset(offset)
        return binarySearchLine(offset, 0, lineCount - 1)
    }

    fun positionAt(offset: Int): SourcePosition {
        val lineIdx = lineIndexAt(offset)
        return SourcePosition(
            line = lineIdx + 1,
            column = (offset - lineStarts[lineIdx]) + 1,
            offset = offset
        )
    }

    internal fun binarySearchLine(offset: Int, minLine: Int, maxLine: Int): Int {
        var low = minLine
        var high = maxLine
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lineStarts[mid] <= offset) {
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return high.coerceAtLeast(minLine)
    }

    internal fun checkOffset(offset: Int) {
        if (offset < 0 || offset > textLength) {
            throw AstException(
                "Offset $offset out of bounds 0..$textLength",
                code = "AST_OFFSET_OUT_OF_BOUNDS"
            )
        }
    }

    private fun checkLineIndex(lineIndex: Int) {
        if (lineIndex < 0 || lineIndex >= lineCount) {
            throw AstException(
                "Line index $lineIndex out of bounds 0..${lineCount - 1}",
                code = "AST_LINE_OUT_OF_BOUNDS"
            )
        }
    }
}
