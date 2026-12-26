package com.nexustools.knode.ast.sql

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstBracketPair
import com.nexustools.knode.ast.model.AstExportRef
import com.nexustools.knode.ast.model.AstFoldingKind
import com.nexustools.knode.ast.model.AstFoldingRange
import com.nexustools.knode.ast.model.AstImportRef
import com.nexustools.knode.ast.model.AstOutlineSymbol
import com.nexustools.knode.ast.model.AstOutlineSymbolKind
import com.nexustools.knode.ast.model.AstProgram
import com.nexustools.knode.ast.model.AstStructuralInfo
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

/**
 * Extracts SQL outline symbols (tables, columns, views, indexes, triggers, functions, CTEs),
 * extensions/imports, folding ranges, and bracket pairs.
 */
internal object SqlStructureExtractor {

    fun extract(doc: SourceDocument, program: AstProgram?, tokens: TokenBuffer?): AstStructuralInfo {
        val folding = ArrayList<AstFoldingRange>()
        val outline = ArrayList<AstOutlineSymbol>()
        val imports = ArrayList<AstImportRef>()
        val exports = ArrayList<AstExportRef>()
        val brackets = if (tokens != null) extractBrackets(tokens) else emptyList()

        if (tokens != null) {
            for (i in 0 until tokens.size) {
                val k = tokens.kindAt(i)
                if ((k == SqlTokenKind.BLOCK_COMMENT || k == SqlTokenKind.DOLLAR_STRING) &&
                    (tokens.flagsAt(i) and SqlTokenKind.FLAG_MULTILINE) != 0
                ) {
                    addFoldIfMultiline(doc, tokens.rangeAt(i), AstFoldingKind.COMMENT, "...", folding)
                }
            }
        }

        if (program != null) {
            for (node in program.children) {
                when (node) {
                    is SqlAstNode.CreateExtensionStmt -> {
                        imports.add(AstImportRef(node.extensionName, node.range))
                    }
                    is SqlAstNode.CreateTableStmt -> {
                        val cols = node.columns.map { col ->
                            AstOutlineSymbol(col.name, col.dataType, AstOutlineSymbolKind.FIELD, col.range, col.nameRange)
                        }
                        outline.add(AstOutlineSymbol(node.tableName, "TABLE", AstOutlineSymbolKind.STRUCT, node.range, node.nameRange, cols))
                        exports.add(AstExportRef(node.tableName, node.range))
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.CLASS, "CREATE TABLE ...", folding)
                    }
                    is SqlAstNode.CreateViewStmt -> {
                        outline.add(
                            AstOutlineSymbol(
                                node.viewName,
                                if (node.isMaterialized) "MATERIALIZED VIEW" else "VIEW",
                                AstOutlineSymbolKind.INTERFACE,
                                node.range,
                                node.nameRange
                            )
                        )
                        exports.add(AstExportRef(node.viewName, node.range))
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.CLASS, "CREATE VIEW ...", folding)
                    }
                    is SqlAstNode.CreateIndexStmt -> {
                        outline.add(AstOutlineSymbol(node.indexName, "INDEX ON ${node.tableName}", AstOutlineSymbolKind.PROPERTY, node.range, node.nameRange))
                    }
                    is SqlAstNode.CreateTriggerStmt -> {
                        outline.add(
                            AstOutlineSymbol(
                                node.triggerName,
                                "${node.timing} ${node.event} ON ${node.tableName}",
                                AstOutlineSymbolKind.METHOD,
                                node.range,
                                node.nameRange
                            )
                        )
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.FUNCTION, "TRIGGER ...", folding)
                    }
                    is SqlAstNode.CreateFunctionStmt -> {
                        outline.add(AstOutlineSymbol(node.functionName, node.returnType ?: "FUNCTION", AstOutlineSymbolKind.FUNCTION, node.range, node.nameRange))
                        exports.add(AstExportRef(node.functionName, node.range))
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.FUNCTION, "FUNCTION ...", folding)
                    }
                    is SqlAstNode.SelectStmt -> {
                        val cteChildren = node.ctes.map { cte ->
                            AstOutlineSymbol(cte.name, "CTE", AstOutlineSymbolKind.MODULE, cte.range, cte.nameRange)
                        }
                        val detail = if (node.fromTables.isNotEmpty()) "FROM ${node.fromTables.joinToString(", ")}" else "SELECT"
                        outline.add(AstOutlineSymbol("SELECT", detail, AstOutlineSymbolKind.SECTION, node.range, node.range, cteChildren))
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.BLOCK, "SELECT ...", folding)
                    }
                    is SqlAstNode.InsertStmt -> {
                        outline.add(AstOutlineSymbol("INSERT ${node.tableName}", null, AstOutlineSymbolKind.RULE, node.range, node.nameRange))
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.BLOCK, "INSERT ...", folding)
                    }
                    is SqlAstNode.UpdateStmt -> {
                        outline.add(AstOutlineSymbol("UPDATE ${node.tableName}", null, AstOutlineSymbolKind.RULE, node.range, node.nameRange))
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.BLOCK, "UPDATE ...", folding)
                    }
                    is SqlAstNode.DeleteStmt -> {
                        outline.add(AstOutlineSymbol("DELETE ${node.tableName}", null, AstOutlineSymbolKind.RULE, node.range, node.nameRange))
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.BLOCK, "DELETE ...", folding)
                    }
                    is SqlAstNode.MergeStmt -> {
                        outline.add(AstOutlineSymbol("MERGE ${node.targetTable}", "USING ${node.sourceTable}", AstOutlineSymbolKind.RULE, node.range, node.nameRange))
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.BLOCK, "MERGE ...", folding)
                    }
                    else -> {}
                }
            }
        }

        return AstStructuralInfo(folding, brackets, outline, imports, exports)
    }

    private fun addFoldIfMultiline(
        doc: SourceDocument,
        range: TextRange,
        kind: AstFoldingKind,
        placeholder: String,
        out: MutableList<AstFoldingRange>
    ) {
        if (range.isEmpty) return
        val startLine = doc.positionAt(range.start).line
        val endLine = doc.positionAt((range.end - 1).coerceAtLeast(range.start)).line
        if (endLine > startLine) out.add(AstFoldingRange(range, startLine, endLine, kind, placeholder))
    }

    private fun extractBrackets(tokens: TokenBuffer): List<AstBracketPair> {
        val pairs = ArrayList<AstBracketPair>()
        var stack = IntArray(64)
        var top = 0
        for (i in 0 until tokens.size) {
            when (tokens.kindAt(i)) {
                SqlTokenKind.LPAREN -> {
                    if (top == stack.size) stack = stack.copyOf(stack.size shl 1)
                    stack[top++] = i
                }
                SqlTokenKind.RPAREN -> {
                    if (top > 0) {
                        val openIdx = stack[--top]
                        pairs.add(AstBracketPair(tokens.rangeAt(openIdx), tokens.rangeAt(i), '(', ')'))
                    }
                }
            }
        }
        return pairs
    }
}
