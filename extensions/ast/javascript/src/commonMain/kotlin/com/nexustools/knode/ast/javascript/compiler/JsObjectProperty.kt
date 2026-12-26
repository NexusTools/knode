package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Object literal entry: key/value property, shorthand, method, getter/setter, or spread.
 */
sealed interface JsObjectProperty : JsCompilerNode {
    data class Property(
        val key: JsExpr,
        val value: JsExpr,
        val computed: Boolean = false,
        val shorthand: Boolean = false,
        val accessorKind: String? = null,
        override val range: TextRange,
        override val kind: String = "object_property"
    ) : JsObjectProperty

    data class Spread(
        val argument: JsExpr,
        override val range: TextRange,
        override val kind: String = "spread_element"
    ) : JsObjectProperty
}
