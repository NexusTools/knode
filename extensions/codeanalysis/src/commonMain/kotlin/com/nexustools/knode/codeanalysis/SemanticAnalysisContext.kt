package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.model.AstParseResult
import com.nexustools.knode.ast.source.SourceDocument

/**
 * Input bundle passed to [SemanticAnalyzer.analyze] containing the document, AST parse result,
 * content hash, and owning [AnalysisWorkspace].
 */
data class SemanticAnalysisContext(
    val uri: String,
    val languageId: String,
    val contentHash: String,
    val document: SourceDocument,
    val parseResult: AstParseResult,
    val workspace: AnalysisWorkspace
)
