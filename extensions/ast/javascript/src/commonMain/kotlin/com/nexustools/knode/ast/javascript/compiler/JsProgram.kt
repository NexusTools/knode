package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

/**
 * Root AST node for a parsed JavaScript or TypeScript compilation unit.
 */
data class JsProgram(
    val document: SourceDocument,
    val statements: List<JsStmt>,
    val isStrict: Boolean,
    override val range: TextRange,
    override val kind: String = "program"
) : JsCompilerNode
