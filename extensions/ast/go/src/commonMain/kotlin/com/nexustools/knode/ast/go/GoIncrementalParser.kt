package com.nexustools.knode.ast.go

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstIncrementalEdit
import com.nexustools.knode.ast.model.AstIncrementalSession
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstParseResult
import com.nexustools.knode.ast.source.SourceDocument

/**
 * Incremental lexer splice + parser for Go documents, reusing unchanged prefix/suffix tokens
 * and converging line lex states across edits.
 */
internal object GoIncrementalParser {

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
            return GoAstLanguagePlugin.parse(newDoc, options)
        }

        val delta = edit.newText.length - (edit.oldEndOffset - edit.startOffset)
        val clampedEditStart = edit.startOffset.coerceIn(0, oldDoc.length)
        val clampedOldEnd = edit.oldEndOffset.coerceIn(clampedEditStart, oldDoc.length)
        var startLine = oldDoc.lineIndex.lineIndexAt(clampedEditStart)
        var prefixCutOffset = oldDoc.lineIndex.lineStart(startLine)

        // Ensure startLine does not begin in the middle of a multi-line token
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

        val newTokens = TokenBuffer(initialCapacity = (oldTokens.size + 16).coerceAtLeast(32))
        for (i in 0 until prefixCount) {
            newTokens.append(
                kind = oldTokens.kindAt(i),
                start = oldTokens.startAt(i),
                end = oldTokens.endAt(i),
                tokenFlags = oldTokens.flagsAt(i)
            )
        }

        val initialMode = GoLexer.MODE_NORMAL
        val newEndOffset = (clampedOldEnd + delta).coerceIn(0, newDoc.length)
        val newEndLine = newDoc.lineIndex.lineIndexAt(newEndOffset)

        val lexer = GoLexer(newText, options.budgetCheck)
        val lexedEdited = lexer.tokenizeLineRange(
            newDoc,
            startLine,
            newEndLine,
            AstLineLexState(startLine - 1, initialMode.toLong(), initialMode)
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
        val cleanSuffixBoundary = suffixIdx == oldTokens.size ||
            (oldTokens.startAt(suffixIdx) >= suffixStartOldOffset &&
                (suffixIdx == 0 || oldTokens.endAt(suffixIdx - 1) <= suffixStartOldOffset))

        if (lexedEdited.endState.primaryMode == GoLexer.MODE_NORMAL && cleanSuffixBoundary) {
            for (i in 0 until lexedEdited.tokens.size) {
                newTokens.append(
                    kind = lexedEdited.tokens.kindAt(i),
                    start = lexedEdited.tokens.startAt(i),
                    end = lexedEdited.tokens.endAt(i),
                    tokenFlags = lexedEdited.tokens.flagsAt(i)
                )
            }
            for (i in suffixIdx until oldTokens.size) {
                newTokens.append(
                    kind = oldTokens.kindAt(i),
                    start = oldTokens.startAt(i) + delta,
                    end = oldTokens.endAt(i) + delta,
                    tokenFlags = oldTokens.flagsAt(i)
                )
            }
        } else {
            // Multi-line state shifted (e.g., opened/closed /* or `); re-lex from startLine to EOF
            val restResult = lexer.tokenizeLineRange(
                newDoc,
                startLine,
                newDoc.lineCount - 1,
                AstLineLexState(startLine - 1, initialMode.toLong(), initialMode)
            )
            for (i in 0 until restResult.tokens.size) {
                newTokens.append(
                    kind = restResult.tokens.kindAt(i),
                    start = restResult.tokens.startAt(i),
                    end = restResult.tokens.endAt(i),
                    tokenFlags = restResult.tokens.flagsAt(i)
                )
            }
        }

        val parsed = GoParser(newDoc, newTokens, options).parseProgram()
        val structural = GoStructureExtractor.extract(newDoc, parsed.program, newTokens)
        return AstParseResult(
            languageId = GoAstLanguagePlugin.id,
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
            override var currentResult: AstParseResult = GoAstLanguagePlugin.parse(doc, options)
                private set

            override fun applyEdit(edit: AstIncrementalEdit): AstParseResult {
                currentResult = parseIncremental(currentResult, edit, options)
                return currentResult
            }

            override fun replaceDocument(text: String): AstParseResult {
                currentResult = GoAstLanguagePlugin.parse(SourceDocument(currentResult.document.path, text), options)
                return currentResult
            }
        }
}
