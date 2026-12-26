package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Binding pattern used in variable declarations, parameters, catch clauses, and destructuring assignments.
 */
sealed interface JsBindingPattern : JsCompilerNode {
    data class Identifier(
        val name: String,
        val optional: Boolean = false,
        val typeAnnotation: JsTypeAnnotation? = null,
        override val range: TextRange,
        override val kind: String = "binding_identifier"
    ) : JsBindingPattern

    data class ArrayPattern(
        val elements: List<JsBindingPattern?>,
        val typeAnnotation: JsTypeAnnotation? = null,
        override val range: TextRange,
        override val kind: String = "array_pattern"
    ) : JsBindingPattern

    data class ObjectPattern(
        val properties: List<Property>,
        val typeAnnotation: JsTypeAnnotation? = null,
        override val range: TextRange,
        override val kind: String = "object_pattern"
    ) : JsBindingPattern

    data class Property(
        val key: String,
        val value: JsBindingPattern,
        val computed: Boolean = false,
        val shorthand: Boolean = false,
        override val range: TextRange,
        override val kind: String = "object_pattern_property"
    ) : JsBindingPattern

    data class RestElement(
        val argument: JsBindingPattern,
        override val range: TextRange,
        override val kind: String = "rest_element"
    ) : JsBindingPattern

    data class AssignmentPattern(
        val left: JsBindingPattern,
        val right: JsExpr,
        override val range: TextRange,
        override val kind: String = "assignment_pattern"
    ) : JsBindingPattern
}
