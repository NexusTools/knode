package com.nexustools.knode.ast.typescript

import com.nexustools.knode.ast.javascript.JavaScriptAstLanguagePlugin
import com.nexustools.knode.ast.javascript.JavaScriptTokenKind
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstFoldingRange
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

internal object TypeScriptIncrementalSupport {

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

        var prefixCount = 0
        while (prefixCount < prevNodes.size && prevNodes[prefixCount].range.end + 1 < edit.startOffset) {
            prefixCount++
        }
        val dirtyOldStart = if (prefixCount == 0) 0 else prevNodes[prefixCount - 1].range.end

        var suffixStartIdx = prefixCount
        while (suffixStartIdx < prevNodes.size && prevNodes[suffixStartIdx].range.start <= edit.oldEndOffset + 1) {
            suffixStartIdx++
        }
        if (suffixStartIdx >= prevNodes.size) return fullParse(newDoc, options)

        val suffixOldStart = prevNodes[suffixStartIdx].range.start
        val suffixNewStart = suffixOldStart + delta
        if (suffixNewStart < dirtyOldStart || suffixNewStart > newDoc.length) return fullParse(newDoc, options)

        val sliceDoc = SourceDocument(newDoc.path, newDoc.text.substring(dirtyOldStart, suffixNewStart))
        val tsOpts = options.copy(dialectFlags = options.dialectFlags or JavaScriptTokenKind.DIALECT_TYPESCRIPT)
        val dirtyRawTokens = JavaScriptAstLanguagePlugin.tokenize(sliceDoc, tsOpts)
        val dirtyTokens = TokenBuffer(dirtyRawTokens.size)
        var braceBal = 0
        var parenBal = 0
        var bracketBal = 0
        for (i in 0 until dirtyRawTokens.size) {
            val k = dirtyRawTokens.kindAt(i)
            when (k) {
                JavaScriptTokenKind.LBRACE -> braceBal++
                JavaScriptTokenKind.RBRACE -> braceBal--
                JavaScriptTokenKind.LPAREN -> parenBal++
                JavaScriptTokenKind.RPAREN -> parenBal--
                JavaScriptTokenKind.LBRACKET -> bracketBal++
                JavaScriptTokenKind.RBRACKET -> bracketBal--
            }
            if (braceBal < 0 || parenBal < 0 || bracketBal < 0) return fullParse(newDoc, options)
            if ((dirtyRawTokens.flagsAt(i) and JavaScriptTokenKind.FLAG_UNTERMINATED) != 0) return fullParse(newDoc, options)
            dirtyTokens.append(k, dirtyRawTokens.startAt(i) + dirtyOldStart, dirtyRawTokens.endAt(i) + dirtyOldStart, dirtyRawTokens.flagsAt(i))
        }
        if (braceBal != 0 || parenBal != 0 || bracketBal != 0) return fullParse(newDoc, options)

        val dirtyResult = TypeScriptParser(newDoc, dirtyTokens, tsOpts).parseRange(0, dirtyTokens.size, dirtyOldStart, suffixNewStart)
        if (dirtyResult.hasErrors) return fullParse(newDoc, options)

        val prefixTokEnd = lowerBoundStart(prevTokens, dirtyOldStart)
        val suffixTokStart = lowerBoundStart(prevTokens, suffixOldStart)
        val mergedTokens = TokenBuffer(prefixTokEnd + dirtyTokens.size + (prevTokens.size - suffixTokStart))
        for (i in 0 until prefixTokEnd) {
            mergedTokens.append(prevTokens.kindAt(i), prevTokens.startAt(i), prevTokens.endAt(i), prevTokens.flagsAt(i))
        }
        for (i in 0 until dirtyTokens.size) {
            mergedTokens.append(dirtyTokens.kindAt(i), dirtyTokens.startAt(i), dirtyTokens.endAt(i), dirtyTokens.flagsAt(i))
        }
        for (i in suffixTokStart until prevTokens.size) {
            mergedTokens.append(prevTokens.kindAt(i), prevTokens.startAt(i) + delta, prevTokens.endAt(i) + delta, prevTokens.flagsAt(i))
        }

        val mergedNodes = ArrayList<AstNode>(prefixCount + (dirtyResult.program?.children?.size ?: 0) + (prevNodes.size - suffixStartIdx))
        for (i in 0 until prefixCount) mergedNodes.add(prevNodes[i])
        dirtyResult.program?.children?.let { mergedNodes.addAll(it) }
        for (i in suffixStartIdx until prevNodes.size) {
            val node = prevNodes[i]
            mergedNodes.add(if (node is TypeScriptAstNode) node.shiftRange(delta) else node)
        }

        val prevStruct = previous.structuralInfo
        val dirtyStruct = dirtyResult.structuralInfo
        val lineCursor = newDoc.newLineCursor()

        return AstParseResult(
            languageId = "typescript",
            document = newDoc,
            program = AstProgram(newDoc, "typescript", mergedNodes),
            tokens = mergedTokens,
            syntaxTree = null,
            diagnostics = spliceList(previous.diagnostics, dirtyOldStart, suffixOldStart, delta, dirtyResult.diagnostics, { it.range }) { d, off ->
                d.copy(range = shiftRange(d.range, off))
            },
            structuralInfo = AstStructuralInfo(
                foldingRanges = spliceFolds(prevStruct.foldingRanges, dirtyOldStart, suffixOldStart, delta, dirtyStruct.foldingRanges, lineCursor),
                bracketPairs = spliceList(prevStruct.bracketPairs, dirtyOldStart, suffixOldStart, delta, dirtyStruct.bracketPairs, { it.openRange }) { bp, off ->
                    bp.copy(openRange = shiftRange(bp.openRange, off), closeRange = shiftRange(bp.closeRange, off))
                },
                outlineSymbols = spliceList(prevStruct.outlineSymbols, dirtyOldStart, suffixOldStart, delta, dirtyStruct.outlineSymbols, { it.range }, ::shiftOutline),
                imports = spliceList(prevStruct.imports, dirtyOldStart, suffixOldStart, delta, dirtyStruct.imports, { it.range }) { imp, off ->
                    imp.copy(range = shiftRange(imp.range, off))
                },
                exports = spliceList(prevStruct.exports, dirtyOldStart, suffixOldStart, delta, dirtyStruct.exports, { it.range }) { exp, off ->
                    exp.copy(range = shiftRange(exp.range, off))
                }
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
            if (rangeOf(item).start >= suffixOldStart) out.add(if (delta == 0) item else shift(item, delta))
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
        for (f in prev) if (f.range.end <= dirtyOldStart) out.add(f)
        out.addAll(dirtyFolds)
        for (f in prev) {
            if (f.range.start >= suffixOldStart) {
                val r = shiftRange(f.range, delta)
                out.add(f.copy(range = r, startLine = lineCursor.positionAt(r.start).line, endLine = lineCursor.positionAt(r.end).line))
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
