package com.nexustools.knode.ast.c.compiler

import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.source.TextRange

/**
 * Root node of a parsed C23 compiler AST.
 */
data class CTranslationUnit(
    val declarations: List<CDecl>,
    val diagnostics: List<AstDiagnostic> = emptyList(),
    val range: TextRange = TextRange.of(0, 0)
)
