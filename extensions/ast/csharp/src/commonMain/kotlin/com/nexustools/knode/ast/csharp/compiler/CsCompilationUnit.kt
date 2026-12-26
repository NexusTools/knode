package com.nexustools.knode.ast.csharp.compiler

import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.source.TextRange

/**
 * Root compiler AST node for a C# 13 source file.
 */
data class CsCompilationUnit(
    val usings: List<CsDecl.UsingDirective>,
    val attributes: List<CsDecl.AttributeSpec>,
    val members: List<CsDecl>,
    val topLevelStatements: List<CsStmt>,
    val diagnostics: List<AstDiagnostic>,
    val range: TextRange
)
