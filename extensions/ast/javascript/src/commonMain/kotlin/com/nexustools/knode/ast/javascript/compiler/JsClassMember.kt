package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Member of a JavaScript/TypeScript `class` body.
 */
sealed interface JsClassMember : JsCompilerNode {
    data class Method(
        val key: String,
        val computed: Boolean = false,
        val methodKind: String = "method", // "constructor", "method", "get", "set"
        val params: List<JsParam>,
        val body: JsStmt.BlockStmt?,
        val returnType: JsTypeAnnotation? = null,
        val typeParameters: String? = null,
        val isStatic: Boolean = false,
        val isAsync: Boolean = false,
        val isGenerator: Boolean = false,
        val isAbstract: Boolean = false,
        val isOverride: Boolean = false,
        val accessibility: String? = null,
        val decorators: List<JsDecorator> = emptyList(),
        override val range: TextRange,
        override val kind: String = "class_method"
    ) : JsClassMember

    data class Field(
        val key: String,
        val computed: Boolean = false,
        val isPrivate: Boolean = false,
        val initializer: JsExpr? = null,
        val typeAnnotation: JsTypeAnnotation? = null,
        val isStatic: Boolean = false,
        val isReadonly: Boolean = false,
        val isAbstract: Boolean = false,
        val isOverride: Boolean = false,
        val isAccessor: Boolean = false,
        val isOptional: Boolean = false,
        val definiteAssignment: Boolean = false,
        val accessibility: String? = null,
        val decorators: List<JsDecorator> = emptyList(),
        override val range: TextRange,
        override val kind: String = "class_field"
    ) : JsClassMember

    data class StaticBlock(
        val body: List<JsStmt>,
        override val range: TextRange,
        override val kind: String = "static_block"
    ) : JsClassMember
}
