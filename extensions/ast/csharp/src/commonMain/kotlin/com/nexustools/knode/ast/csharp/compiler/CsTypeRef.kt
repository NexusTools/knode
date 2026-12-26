package com.nexustools.knode.ast.csharp.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Compiler AST representation of a C# 13 type reference.
 */
sealed interface CsTypeRef {
    val range: TextRange

    data class Predefined(
        val name: String,
        override val range: TextRange
    ) : CsTypeRef

    data class Named(
        val name: String,
        val qualifier: CsTypeRef? = null,
        val aliasQualifier: String? = null,
        override val range: TextRange
    ) : CsTypeRef

    data class Generic(
        val target: CsTypeRef,
        val typeArguments: List<CsTypeRef>,
        override val range: TextRange
    ) : CsTypeRef

    data class Array(
        val elementType: CsTypeRef,
        val ranks: List<Int>,
        override val range: TextRange
    ) : CsTypeRef

    data class Nullable(
        val elementType: CsTypeRef,
        override val range: TextRange
    ) : CsTypeRef

    data class TupleElement(
        val type: CsTypeRef,
        val name: String?,
        val range: TextRange
    )

    data class Tuple(
        val elements: List<TupleElement>,
        override val range: TextRange
    ) : CsTypeRef

    data class RefType(
        val elementType: CsTypeRef,
        val isReadOnly: Boolean = false,
        override val range: TextRange
    ) : CsTypeRef

    data class Pointer(
        val elementType: CsTypeRef,
        override val range: TextRange
    ) : CsTypeRef

    data class FunctionPointer(
        val callingConvention: String?,
        val parameterTypes: List<CsTypeRef>,
        val returnType: CsTypeRef,
        override val range: TextRange
    ) : CsTypeRef

    data class Error(
        val text: String,
        override val range: TextRange
    ) : CsTypeRef
}
