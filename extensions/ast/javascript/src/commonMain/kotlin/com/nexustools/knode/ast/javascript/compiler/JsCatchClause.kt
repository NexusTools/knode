package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `catch (param) { ... }` or optional-catch-binding `catch { ... }` clause.
 */
data class JsCatchClause(
    val param: JsBindingPattern?,
    val body: JsStmt.BlockStmt,
    override val range: TextRange,
    override val kind: String = "catch_clause"
) : JsCompilerNode
