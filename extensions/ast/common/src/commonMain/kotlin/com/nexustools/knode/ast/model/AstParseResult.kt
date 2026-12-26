package com.nexustools.knode.ast.model

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.syntax.SyntaxTree

/**
 * Complete output produced by parsing a [SourceDocument].
 */
data class AstParseResult(
    val languageId: String,
    val document: SourceDocument,
    val program: AstProgram?,
    val tokens: TokenBuffer?,
    val syntaxTree: SyntaxTree?,
    val diagnostics: List<AstDiagnostic>,
    val structuralInfo: AstStructuralInfo
) {
    val hasErrors: Boolean
        get() = diagnostics.any { it.severity == AstDiagnosticSeverity.ERROR }
}
