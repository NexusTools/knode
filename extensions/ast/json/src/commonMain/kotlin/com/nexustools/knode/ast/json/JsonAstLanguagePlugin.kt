package com.nexustools.knode.ast.json

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstIncrementalEdit
import com.nexustools.knode.ast.model.AstIncrementalSession
import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstParseResult
import com.nexustools.knode.ast.model.AstStructuralInfo
import com.nexustools.knode.ast.registry.AstLanguagePlugin
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.registry.AstLineLexResult
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.nulllogger.NullLogger

/**
 * KNode AST language plugin supporting JSON, JSONC, and JSON5.
 */
object JsonAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "json")

    override val id: String = AstLanguageId.JSON
    override val displayName: String = "JSON"
    override val fileExtensions: Set<String> = setOf("json", "jsonc", "json5")
    override val fileNames: Set<String> = setOf(".babelrc", ".eslintrc", ".prettierrc")
    override val mimeTypes: Set<String> = setOf(
        "application/json",
        "application/jsonc",
        "application/json5",
        "text/json"
    )
    override val dialectIds: Set<String> = setOf("json", "jsonc", "json5")

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered JsonAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        JsonLexer.tokenize(doc, options)

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = JsonLexer.tokenizeLineRange(doc, startLine, endLine, initialState)

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val tokens = tokenize(doc, options)
        val dialect = JsonDialect.resolve(doc.path, options)
        return JsonParser(doc, tokens, dialect, options).parse()
    }

    fun parseIncremental(
        previous: AstParseResult,
        edit: AstIncrementalEdit,
        options: AstParseOptions = AstParseOptions()
    ): AstParseResult {
        val updatedText = edit.applyTo(previous.document.text)
        val updatedDoc = SourceDocument(previous.document.path, updatedText)
        val prevTokens = previous.tokens
        val tokens = if (prevTokens != null && options.symbolInterner == null && options.budgetCheck == null) {
            spliceTokens(previous.document, updatedDoc, prevTokens, edit, options)
        } else {
            tokenize(updatedDoc, options)
        }
        val dialect = JsonDialect.resolve(updatedDoc.path, options)
        return JsonParser(updatedDoc, tokens, dialect, options).parse()
    }

    override fun createIncrementalSession(
        doc: SourceDocument,
        options: AstParseOptions
    ): AstIncrementalSession = object : AstIncrementalSession {
        override var currentResult: AstParseResult = parse(doc, options)
            private set

        override fun applyEdit(edit: AstIncrementalEdit): AstParseResult {
            currentResult = parseIncremental(currentResult, edit, options)
            return currentResult
        }

        override fun replaceDocument(text: String): AstParseResult {
            currentResult = parse(SourceDocument(currentResult.document.path, text), options)
            return currentResult
        }
    }

    override fun extractStructure(result: AstParseResult): AstStructuralInfo =
        result.structuralInfo

    private fun spliceTokens(
        oldDoc: SourceDocument,
        newDoc: SourceDocument,
        oldTokens: TokenBuffer,
        edit: AstIncrementalEdit,
        options: AstParseOptions
    ): TokenBuffer {
        if (oldTokens.size == 0) {
            return JsonLexer.tokenize(newDoc, options)
        }
        val editLine = oldDoc.lineIndex.lineIndexAt(edit.startOffset.coerceAtMost(oldDoc.length))
        val safeLineStart = oldDoc.lineRange(editLine).start

        var prefixCount = 0
        while (prefixCount < oldTokens.size && oldTokens.endAt(prefixCount) <= safeLineStart) {
            prefixCount++
        }
        // If a token spans across safeLineStart (e.g., multiline block comment), fall back cleanly.
        if (prefixCount < oldTokens.size && oldTokens.startAt(prefixCount) < safeLineStart) {
            return JsonLexer.tokenize(newDoc, options)
        }
        val delta = edit.newText.length - (edit.oldEndOffset - edit.startOffset)

        val result = TokenBuffer(oldTokens.size + 16)
        for (i in 0 until prefixCount) {
            val idx = result.append(
                oldTokens.kindAt(i),
                oldTokens.startAt(i),
                oldTokens.endAt(i),
                oldTokens.flagsAt(i)
            )
            val dec = oldTokens.decodedTextAt(i)
            if (dec != null) result.putDecodedText(idx, dec)
        }

        var suffixStartIdx = prefixCount
        while (suffixStartIdx < oldTokens.size && oldTokens.startAt(suffixStartIdx) < edit.oldEndOffset) {
            suffixStartIdx++
        }
        var currentLine = editLine
        while (currentLine < newDoc.lineCount) {
            val lineRes = JsonLexer.tokenizeLineRange(newDoc, currentLine, currentLine, null)
            if (lineRes.endState.primaryMode != 0) {
                return JsonLexer.tokenize(newDoc, options)
            }
            val lt = lineRes.tokens
            for (i in 0 until lt.size) {
                val idx = result.append(lt.kindAt(i), lt.startAt(i), lt.endAt(i), lt.flagsAt(i))
                val dec = lt.decodedTextAt(i)
                if (dec != null) result.putDecodedText(idx, dec)
            }
            val lineEnd = newDoc.lineRange(currentLine).end
            if (lineEnd >= edit.startOffset + edit.newText.length) {
                while (suffixStartIdx < oldTokens.size && oldTokens.startAt(suffixStartIdx) + delta <= lineEnd) {
                    suffixStartIdx++
                }
                if (suffixStartIdx < oldTokens.size) {
                    val nextOldStartInNew = oldTokens.startAt(suffixStartIdx) + delta
                    val nextOldLineInNew = newDoc.lineIndex.lineIndexAt(nextOldStartInNew)
                    if (nextOldLineInNew > currentLine) {
                        for (i in suffixStartIdx until oldTokens.size) {
                            val idx = result.append(
                                oldTokens.kindAt(i),
                                oldTokens.startAt(i) + delta,
                                oldTokens.endAt(i) + delta,
                                oldTokens.flagsAt(i)
                            )
                            val dec = oldTokens.decodedTextAt(i)
                            if (dec != null) result.putDecodedText(idx, dec)
                        }
                        return result
                    }
                } else {
                    return result
                }
            }
            currentLine++
        }
        return result
    }
}
