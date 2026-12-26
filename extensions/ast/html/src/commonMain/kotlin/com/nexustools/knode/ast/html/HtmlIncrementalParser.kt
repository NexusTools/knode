package com.nexustools.knode.ast.html

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstIncrementalEdit
import com.nexustools.knode.ast.model.AstIncrementalSession
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstParseResult
import com.nexustools.knode.ast.source.SourceDocument

/**
 * Incremental lexer splice + parser for HTML5 / XML / SVG documents.
 */
internal object HtmlIncrementalParser {

    fun parseIncremental(
        previous: AstParseResult,
        edit: AstIncrementalEdit,
        options: AstParseOptions
    ): AstParseResult {
        val oldDoc = previous.document
        val newText = edit.applyTo(oldDoc.text)
        val newDoc = SourceDocument(oldDoc.path, newText)
        val oldTokens = previous.tokens

        if (oldTokens == null || oldDoc.length == 0 || newDoc.length == 0) {
            return HtmlAstLanguagePlugin.parse(newDoc, options)
        }

        val delta = edit.newText.length - (edit.oldEndOffset - edit.startOffset)
        val clampedEditStart = edit.startOffset.coerceIn(0, oldDoc.length)
        val clampedOldEnd = edit.oldEndOffset.coerceIn(clampedEditStart, oldDoc.length)
        var startLine = oldDoc.lineIndex.lineIndexAt(clampedEditStart)
        var prefixCutOffset = oldDoc.lineIndex.lineStart(startLine)

        var prefixCount = 0
        while (prefixCount < oldTokens.size && oldTokens.endAt(prefixCount) <= prefixCutOffset) {
            prefixCount++
        }
        if (prefixCount < oldTokens.size && oldTokens.startAt(prefixCount) < prefixCutOffset) {
            startLine = oldDoc.lineIndex.lineIndexAt(oldTokens.startAt(prefixCount))
            prefixCutOffset = oldDoc.lineIndex.lineStart(startLine)
            prefixCount = 0
            while (prefixCount < oldTokens.size && oldTokens.endAt(prefixCount) <= prefixCutOffset) {
                prefixCount++
            }
        }

        // If prefix ends inside an unclosed tag or rawtext, re-lex cleanly
        if (prefixCount > 0) {
            val prevKind = oldTokens.kindAt(prefixCount - 1)
            if (prevKind != HtmlTokenKind.TAG_CLOSE && prevKind != HtmlTokenKind.TAG_SELF_CLOSE &&
                prevKind != HtmlTokenKind.TEXT && prevKind != HtmlTokenKind.COMMENT &&
                prevKind != HtmlTokenKind.DOCTYPE && prevKind != HtmlTokenKind.CDATA &&
                prevKind != HtmlTokenKind.PI && prevKind != HtmlTokenKind.ENTITY_REF
            ) {
                return HtmlAstLanguagePlugin.parse(newDoc, options)
            }
        }

        val newTokens = TokenBuffer(initialCapacity = (oldTokens.size + 16).coerceAtLeast(32))
        for (i in 0 until prefixCount) {
            newTokens.append(oldTokens.kindAt(i), oldTokens.startAt(i), oldTokens.endAt(i), oldTokens.flagsAt(i))
        }

        val newEndOffset = (clampedOldEnd + delta).coerceIn(0, newDoc.length)
        val newEndLine = newDoc.lineIndex.lineIndexAt(newEndOffset)
        val lexedEdited = HtmlLexer(newText, options.budgetCheck).tokenizeLineRange(
            newDoc,
            startLine,
            newEndLine,
            AstLineLexState(startLine - 1, 0L, HtmlLexer.MODE_DATA)
        )

        val suffixStartNewOffset = if (newEndLine + 1 < newDoc.lineCount) {
            newDoc.lineIndex.lineStart(newEndLine + 1)
        } else {
            newDoc.length
        }
        val suffixStartOldOffset = (suffixStartNewOffset - delta).coerceAtLeast(clampedOldEnd)
        var suffixIdx = prefixCount
        while (suffixIdx < oldTokens.size && oldTokens.startAt(suffixIdx) < suffixStartOldOffset) {
            suffixIdx++
        }
        val cleanSuffix = suffixIdx == oldTokens.size ||
            (oldTokens.startAt(suffixIdx) >= suffixStartOldOffset &&
                (suffixIdx == 0 || oldTokens.endAt(suffixIdx - 1) <= suffixStartOldOffset))

        if (lexedEdited.endState.primaryMode == HtmlLexer.MODE_DATA && cleanSuffix) {
            for (i in 0 until lexedEdited.tokens.size) {
                newTokens.append(
                    lexedEdited.tokens.kindAt(i),
                    lexedEdited.tokens.startAt(i),
                    lexedEdited.tokens.endAt(i),
                    lexedEdited.tokens.flagsAt(i)
                )
            }
            for (i in suffixIdx until oldTokens.size) {
                newTokens.append(
                    oldTokens.kindAt(i),
                    oldTokens.startAt(i) + delta,
                    oldTokens.endAt(i) + delta,
                    oldTokens.flagsAt(i)
                )
            }
        } else {
            return HtmlAstLanguagePlugin.parse(newDoc, options)
        }

        val parsed = HtmlParser(newDoc, newTokens, options).parseDocument()
        val structural = HtmlStructureExtractor.extract(newDoc, parsed.program, newTokens)
        return AstParseResult(
            languageId = HtmlAstLanguagePlugin.id,
            document = newDoc,
            program = parsed.program,
            tokens = newTokens,
            syntaxTree = parsed.syntaxTree,
            diagnostics = parsed.diagnostics,
            structuralInfo = structural
        )
    }

    fun createSession(doc: SourceDocument, options: AstParseOptions): AstIncrementalSession =
        object : AstIncrementalSession {
            override var currentResult: AstParseResult = HtmlAstLanguagePlugin.parse(doc, options)
                private set

            override fun applyEdit(edit: AstIncrementalEdit): AstParseResult {
                currentResult = parseIncremental(currentResult, edit, options)
                return currentResult
            }

            override fun replaceDocument(text: String): AstParseResult {
                currentResult = HtmlAstLanguagePlugin.parse(SourceDocument(currentResult.document.path, text), options)
                return currentResult
            }
        }
}
