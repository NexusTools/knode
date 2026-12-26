package com.nexustools.knode.ast.source

/**
 * Monotonic amortized `O(1)` sequential line cursor over a [LineIndex],
 * falling back to binary search on backward jumps or large forward skips.
 */
class LineCursor(private val index: LineIndex) {
    private var currentLineIdx: Int = 0
    private var lastOffset: Int = 0

    fun positionAt(offset: Int): SourcePosition {
        index.checkOffset(offset)
        val starts = index.lineStarts
        val count = index.lineCount

        if (offset < lastOffset) {
            currentLineIdx = index.binarySearchLine(offset, 0, currentLineIdx)
        } else if (offset > lastOffset) {
            if (currentLineIdx + 16 < count && starts[currentLineIdx + 16] <= offset) {
                currentLineIdx = index.binarySearchLine(offset, currentLineIdx + 16, count - 1)
            } else {
                while (currentLineIdx + 1 < count && starts[currentLineIdx + 1] <= offset) {
                    currentLineIdx++
                }
            }
        }
        lastOffset = offset
        return SourcePosition(
            line = currentLineIdx + 1,
            column = (offset - starts[currentLineIdx]) + 1,
            offset = offset
        )
    }

    fun reset() {
        currentLineIdx = 0
        lastOffset = 0
    }
}
