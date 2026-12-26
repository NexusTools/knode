package com.nexustools.knode.ast.python.compiler

import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.source.TextRange

/**
 * Root node of a parsed Python 3.13 compiler AST.
 */
data class PyProgram(
    val body: List<PyStmt>,
    val range: TextRange,
    val diagnostics: List<AstDiagnostic> = emptyList()
)
