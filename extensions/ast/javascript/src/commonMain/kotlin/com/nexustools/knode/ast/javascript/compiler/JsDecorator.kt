package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Decorator attached to a class or class member (`@expr`).
 */
data class JsDecorator(
    val expression: JsExpr,
    override val range: TextRange,
    override val kind: String = "decorator"
) : JsCompilerNode
