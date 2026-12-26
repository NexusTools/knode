package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Function, method, arrow, or constructor parameter with optional TS modifiers/types and default value.
 */
data class JsParam(
    val pattern: JsBindingPattern,
    val defaultValue: JsExpr? = null,
    val isRest: Boolean = false,
    val isOptional: Boolean = false,
    val typeAnnotation: JsTypeAnnotation? = null,
    val accessibility: String? = null,
    val isReadonly: Boolean = false,
    val isOverride: Boolean = false,
    val decorators: List<JsDecorator> = emptyList(),
    override val range: TextRange,
    override val kind: String = "parameter"
) : JsCompilerNode
