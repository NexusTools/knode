package com.nexustools.knode.ast.javascript

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.model.AstExportRef
import com.nexustools.knode.ast.model.AstFoldingKind
import com.nexustools.knode.ast.model.AstFoldingRange
import com.nexustools.knode.ast.model.AstImportRef
import com.nexustools.knode.ast.model.AstIncrementalEdit
import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstOutlineSymbol
import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstParseResult
import com.nexustools.knode.ast.model.AstProgram
import com.nexustools.knode.ast.model.AstStructuralInfo
import com.nexustools.knode.ast.source.LineCursor
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

internal object JavaScriptIncrementalSupport {

    fun parseIncremental(
        previous: AstParseResult,
        edit: AstIncrementalEdit,
        newDoc: SourceDocument,
        options: AstParseOptions,
        fullParse: (SourceDocument, AstParseOptions) -> AstParseResult
    ): AstParseResult {
        val prevProgram = previous.program ?: return fullParse(newDoc, options)
        val prevTokens = previous.tokens ?: return fullParse(newDoc, options)
        if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST || previous.hasErrors || prevProgram.children.isEmpty()) {
            return fullParse(newDoc, options)
        }
        val prevNodes = prevProgram.children
        val delta = edit.newText.length - (edit.oldEndOffset - edit.startOffset)

        // Find unchanged prefix top-level declarations strictly before the edit (with 1-char guard)
        var prefixCount = 0
        while (prefixCount < prevNodes.size) {
            val node = prevNodes[prefixCount]
            if (node.range.end + 1 < edit.startOffset) {
                prefixCount++
            } else {
                break
            }
        }
        val dirtyOldStart = if (prefixCount == 0) 0 else prevNodes[prefixCount - 1].range.end

        // Find first unchanged suffix declaration strictly after oldEndOffset
        var suffixStartIdx = prefixCount
        while (suffixStartIdx < prevNodes.size) {
            val node = prevNodes[suffixStartIdx]
            if (node.range.start <= edit.oldEndOffset + 1) {
                suffixStartIdx++
            } else {
                break
            }
        }
        if (suffixStartIdx >= prevNodes.size) {
            return fullParse(newDoc, options)
        }

        // Candidate suffix starts at prevNodes[suffixStartIdx].range.start in old document
        val suffixOldStart = prevNodes[suffixStartIdx].range.start
        val suffixNewStart = suffixOldStart + delta
        if (suffixNewStart < dirtyOldStart || suffixNewStart > newDoc.length) {
            return fullParse(newDoc, options)
        }

        // Re-lex ONLY the dirty window [dirtyOldStart, suffixNewStart)
        val isTs = (options.dialectFlags and JavaScriptTokenKind.DIALECT_TYPESCRIPT) != 0
        val lexer = JavaScriptLexer(newDoc.text, isTypeScript = isTs, budgetCheck = options.budgetCheck)
        val (dirtyTokens, endState) = lexer.tokenizeRange(dirtyOldStart, suffixNewStart, 0, null)
        if (endState.primaryMode != JavaScriptLexer.MODE_NORMAL || endState.modeStackHash != 0L) {
            return fullParse(newDoc, options)
        }
        // Verify balanced delimiters across the dirty token slice
        var braceBalance = 0
        var parenBalance = 0
        var bracketBalance = 0
        for (i in 0 until dirtyTokens.size) {
            when (dirtyTokens.kindAt(i)) {
                JavaScriptTokenKind.LBRACE -> braceBalance++
                JavaScriptTokenKind.RBRACE -> braceBalance--
                JavaScriptTokenKind.LPAREN -> parenBalance++
                JavaScriptTokenKind.RPAREN -> parenBalance--
                JavaScriptTokenKind.LBRACKET -> bracketBalance++
                JavaScriptTokenKind.RBRACKET -> bracketBalance--
            }
            if (braceBalance < 0 || parenBalance < 0 || bracketBalance < 0) {
                return fullParse(newDoc, options)
            }
        }
        if (braceBalance != 0 || parenBalance != 0 || bracketBalance != 0) {
            return fullParse(newDoc, options)
        }

        // Parse dirty tokens in isolation
        val dirtyResult = JavaScriptParser(newDoc, dirtyTokens, options, previous.languageId)
            .parseRange(0, dirtyTokens.size, dirtyOldStart, suffixNewStart)
        if (dirtyResult.hasErrors) {
            return fullParse(newDoc, options)
        }

        // Splice TokenBuffer: prefix tokens (< dirtyOldStart) + dirtyTokens + shifted suffix tokens (>= suffixOldStart)
        val prefixTokEnd = lowerBoundStart(prevTokens, dirtyOldStart)
        val suffixTokStart = lowerBoundStart(prevTokens, suffixOldStart)
        val suffixTokCount = prevTokens.size - suffixTokStart
        val mergedTokens = TokenBuffer(prefixTokEnd + dirtyTokens.size + suffixTokCount)
        for (i in 0 until prefixTokEnd) {
            val idx = mergedTokens.append(prevTokens.kindAt(i), prevTokens.startAt(i), prevTokens.endAt(i), prevTokens.flagsAt(i))
            prevTokens.decodedTextAt(i)?.let { mergedTokens.putDecodedText(idx, it) }
        }
        for (i in 0 until dirtyTokens.size) {
            val idx = mergedTokens.append(dirtyTokens.kindAt(i), dirtyTokens.startAt(i), dirtyTokens.endAt(i), dirtyTokens.flagsAt(i))
            dirtyTokens.decodedTextAt(i)?.let { mergedTokens.putDecodedText(idx, it) }
        }
        for (i in suffixTokStart until prevTokens.size) {
            val idx = mergedTokens.append(
                prevTokens.kindAt(i),
                prevTokens.startAt(i) + delta,
                prevTokens.endAt(i) + delta,
                prevTokens.flagsAt(i)
            )
            prevTokens.decodedTextAt(i)?.let { mergedTokens.putDecodedText(idx, it) }
        }

        // Splice AST nodes
        val mergedNodes = ArrayList<AstNode>(prefixCount + (dirtyResult.program?.children?.size ?: 0) + (prevNodes.size - suffixStartIdx))
        for (i in 0 until prefixCount) {
            mergedNodes.add(prevNodes[i])
        }
        dirtyResult.program?.children?.let { mergedNodes.addAll(it) }
        for (i in suffixStartIdx until prevNodes.size) {
            val node = prevNodes[i]
            mergedNodes.add(if (node is JavaScriptAstNode) node.shiftRange(delta) else node)
        }

        // Splice structural metadata
        val prevStruct = previous.structuralInfo
        val dirtyStruct = dirtyResult.structuralInfo
        val mergedOutline = spliceList(
            prevStruct.outlineSymbols,
            dirtyOldStart,
            suffixOldStart,
            delta,
            dirtyStruct.outlineSymbols,
            { it.range },
            { s, d -> shiftOutline(s, d) }
        )
        val mergedImports = spliceList(
            prevStruct.imports,
            dirtyOldStart,
            suffixOldStart,
            delta,
            dirtyStruct.imports,
            { it.range },
            { imp, d -> imp.copy(range = shiftRange(imp.range, d)) }
        )
        val mergedExports = spliceList(
            prevStruct.exports,
            dirtyOldStart,
            suffixOldStart,
            delta,
            dirtyStruct.exports,
            { it.range },
            { exp, d -> exp.copy(range = shiftRange(exp.range, d)) }
        )
        val mergedBrackets = spliceList(
            prevStruct.bracketPairs,
            dirtyOldStart,
            suffixOldStart,
            delta,
            dirtyStruct.bracketPairs,
            { it.openRange },
            { bp, d -> bp.copy(openRange = shiftRange(bp.openRange, d), closeRange = shiftRange(bp.closeRange, d)) }
        )
        val lineCursor = newDoc.newLineCursor()
        val mergedFolds = spliceFolds(prevStruct.foldingRanges, dirtyOldStart, suffixOldStart, delta, dirtyStruct.foldingRanges, lineCursor)

        val mergedDiagnostics = spliceList(
            previous.diagnostics,
            dirtyOldStart,
            suffixOldStart,
            delta,
            dirtyResult.diagnostics,
            { it.range },
            { diag, d -> diag.copy(range = shiftRange(diag.range, d)) }
        )

        return AstParseResult(
            languageId = previous.languageId,
            document = newDoc,
            program = AstProgram(newDoc, previous.languageId, mergedNodes),
            tokens = mergedTokens,
            syntaxTree = null,
            diagnostics = mergedDiagnostics,
            structuralInfo = AstStructuralInfo(
                foldingRanges = mergedFolds,
                bracketPairs = mergedBrackets,
                outlineSymbols = mergedOutline,
                imports = mergedImports,
                exports = mergedExports
            )
        )
    }

    private fun lowerBoundStart(tokens: TokenBuffer, offset: Int): Int {
        var lo = 0
        var hi = tokens.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (tokens.startAt(mid) < offset) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private inline fun <T> spliceList(
        prev: List<T>,
        dirtyOldStart: Int,
        suffixOldStart: Int,
        delta: Int,
        dirtyItems: List<T>,
        rangeOf: (T) -> TextRange,
        shift: (T, Int) -> T
    ): List<T> {
        val out = ArrayList<T>(prev.size + dirtyItems.size)
        for (item in prev) {
            if (rangeOf(item).end <= dirtyOldStart) out.add(item)
        }
        out.addAll(dirtyItems)
        for (item in prev) {
            if (rangeOf(item).start >= suffixOldStart) {
                out.add(if (delta == 0) item else shift(item, delta))
            }
        }
        return out
    }

    private fun spliceFolds(
        prev: List<AstFoldingRange>,
        dirtyOldStart: Int,
        suffixOldStart: Int,
        delta: Int,
        dirtyFolds: List<AstFoldingRange>,
        lineCursor: LineCursor
    ): List<AstFoldingRange> {
        val out = ArrayList<AstFoldingRange>(prev.size + dirtyFolds.size)
        for (f in prev) {
            if (f.range.end <= dirtyOldStart) out.add(f)
        }
        out.addAll(dirtyFolds)
        for (f in prev) {
            if (f.range.start >= suffixOldStart) {
                val r = shiftRange(f.range, delta)
                val sLine = lineCursor.positionAt(r.start).line
                val eLine = lineCursor.positionAt(r.end).line
                out.add(f.copy(range = r, startLine = sLine, endLine = eLine))
            }
        }
        return out
    }

    private fun shiftOutline(sym: AstOutlineSymbol, delta: Int): AstOutlineSymbol =
        sym.copy(
            range = shiftRange(sym.range, delta),
            selectionRange = shiftRange(sym.selectionRange, delta),
            children = if (sym.children.isEmpty()) emptyList() else sym.children.map { shiftOutline(it, delta) }
        )

    private fun shiftRange(r: TextRange, delta: Int): TextRange =
        if (delta == 0) r else TextRange.of(r.start + delta, r.end + delta)
}
