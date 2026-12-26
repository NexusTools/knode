package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Structured TypeScript type AST hierarchy parsed from raw type annotation text.
 */
sealed interface JsTypeNode {
    val range: TextRange

    data class Primitive(
        val name: String,
        override val range: TextRange
    ) : JsTypeNode

    data class TypeRef(
        val name: String,
        override val range: TextRange
    ) : JsTypeNode

    data class Generic(
        val base: JsTypeNode,
        val typeArguments: List<JsTypeNode>,
        override val range: TextRange
    ) : JsTypeNode

    data class Array(
        val elementType: JsTypeNode,
        override val range: TextRange
    ) : JsTypeNode

    data class Tuple(
        val elements: List<TupleElement>,
        override val range: TextRange
    ) : JsTypeNode {
        data class TupleElement(
            val type: JsTypeNode,
            val label: String? = null,
            val optional: Boolean = false,
            val rest: Boolean = false,
            val range: TextRange = type.range
        )
    }

    data class Union(
        val types: List<JsTypeNode>,
        override val range: TextRange
    ) : JsTypeNode

    data class Intersection(
        val types: List<JsTypeNode>,
        override val range: TextRange
    ) : JsTypeNode

    data class Function(
        val parameters: List<FunctionParam>,
        val returnType: JsTypeNode,
        val typeParameters: List<String> = emptyList(),
        override val range: TextRange
    ) : JsTypeNode {
        data class FunctionParam(
            val name: String?,
            val type: JsTypeNode,
            val optional: Boolean = false,
            val rest: Boolean = false,
            val range: TextRange = type.range
        )
    }

    data class ObjectLiteral(
        val members: List<PropertySignature>,
        override val range: TextRange
    ) : JsTypeNode {
        data class PropertySignature(
            val name: String,
            val type: JsTypeNode,
            val optional: Boolean = false,
            val readonly: Boolean = false,
            val range: TextRange = type.range
        )
    }

    data class Literal(
        val raw: String,
        val valueKind: String, // "string", "number", "boolean", "bigint"
        override val range: TextRange
    ) : JsTypeNode

    data class IndexedAccess(
        val objectType: JsTypeNode,
        val indexType: JsTypeNode,
        override val range: TextRange
    ) : JsTypeNode

    data class Conditional(
        val checkType: JsTypeNode,
        val extendsType: JsTypeNode,
        val trueType: JsTypeNode,
        val falseType: JsTypeNode,
        override val range: TextRange
    ) : JsTypeNode

    data class KeyOf(
        val operand: JsTypeNode,
        override val range: TextRange
    ) : JsTypeNode

    data class TypeOf(
        val operand: String,
        override val range: TextRange
    ) : JsTypeNode

    data class Nullable(
        val inner: JsTypeNode,
        override val range: TextRange
    ) : JsTypeNode

    data class Unknown(
        val raw: String,
        override val range: TextRange
    ) : JsTypeNode
}
