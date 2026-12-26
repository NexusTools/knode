package com.nexustools.knode.ast.cpp.compiler

import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.source.TextRange

/**
 * Root node of a parsed C++23 compiler AST.
 */
data class CppTranslationUnit(
    val declarations: List<CppDecl>,
    val diagnostics: List<AstDiagnostic> = emptyList(),
    val range: TextRange = TextRange.of(0, 0)
)
