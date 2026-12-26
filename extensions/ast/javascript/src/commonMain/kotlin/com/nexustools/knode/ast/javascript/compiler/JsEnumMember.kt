package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Member inside a TypeScript `enum` declaration.
 */
data class JsEnumMember(
    val name: String,
    val initializer: JsExpr? = null,
    override val range: TextRange,
    override val kind: String = "enum_member"
) : JsCompilerNode
