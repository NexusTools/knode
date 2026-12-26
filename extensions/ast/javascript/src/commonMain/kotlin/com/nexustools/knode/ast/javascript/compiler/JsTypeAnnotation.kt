package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * TypeScript type annotation node.
 * Preserves the exact raw source text alongside the packed [TextRange].
 */
data class JsTypeAnnotation(
    val raw: String,
    override val range: TextRange,
    val typeNode: JsTypeNode? = null,
    override val kind: String = "type_annotation"
) : JsCompilerNode
