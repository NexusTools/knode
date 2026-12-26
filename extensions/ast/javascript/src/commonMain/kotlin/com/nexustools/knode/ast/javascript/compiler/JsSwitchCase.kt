package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `case test: ...` or `default: ...` clause in a `switch` statement.
 */
data class JsSwitchCase(
    val test: JsExpr?,
    val consequent: List<JsStmt>,
    override val range: TextRange,
    override val kind: String = "switch_case"
) : JsCompilerNode
