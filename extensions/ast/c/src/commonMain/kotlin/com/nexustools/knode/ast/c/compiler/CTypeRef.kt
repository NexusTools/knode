package com.nexustools.knode.ast.c.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Type reference in the C23 compiler AST.
 */
sealed class CTypeRef {
    abstract val range: TextRange

    data class Primitive(
        val name: String,
        override val range: TextRange
    ) : CTypeRef()

    data class Pointer(
        val target: CTypeRef,
        val qualifiers: List<String> = emptyList(),
        override val range: TextRange
    ) : CTypeRef()

    data class Array(
        val element: CTypeRef,
        val size: CExpr? = null,
        override val range: TextRange
    ) : CTypeRef()

    data class StructRef(
        val name: String,
        override val range: TextRange
    ) : CTypeRef()

    data class UnionRef(
        val name: String,
        override val range: TextRange
    ) : CTypeRef()

    data class EnumRef(
        val name: String,
        override val range: TextRange
    ) : CTypeRef()

    data class TypedefRef(
        val name: String,
        override val range: TextRange
    ) : CTypeRef()

    data class FunctionPointer(
        val returnType: CTypeRef,
        val paramTypes: List<CTypeRef>,
        val isVariadic: Boolean = false,
        override val range: TextRange
    ) : CTypeRef()

    data class Qualified(
        val qualifiers: List<String>,
        val base: CTypeRef,
        override val range: TextRange
    ) : CTypeRef()
}
