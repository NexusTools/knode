package com.nexustools.knode.ast.source

/**
 * Immutable source document pairing a path with raw text and a lazily built [LineIndex].
 */
class SourceDocument(
    val path: String,
    val text: String
) {
    val lineIndex: LineIndex by lazy { LineIndex(text) }

    val length: Int
        get() = text.length

    val lineCount: Int
        get() = lineIndex.lineCount

    fun newLineCursor(): LineCursor = LineCursor(lineIndex)

    fun positionAt(offset: Int): SourcePosition = lineIndex.positionAt(offset)

    fun lineRange(lineIndex: Int): TextRange = this.lineIndex.lineRange(lineIndex)

    fun lineText(lineIndex: Int): String = lineRange(lineIndex).slice(text)

    fun spanOf(range: TextRange): SourceSpan {
        val startPos = positionAt(range.start)
        val endPos = positionAt(range.end)
        return SourceSpan(
            file = path,
            startLine = startPos.line,
            startColumn = startPos.column,
            endLine = endPos.line,
            endColumn = endPos.column,
            startOffset = range.start,
            endOffset = range.end
        )
    }

    fun slice(range: TextRange): String = range.slice(text)
}
