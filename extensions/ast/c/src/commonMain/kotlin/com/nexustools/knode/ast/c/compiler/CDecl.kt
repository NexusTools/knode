package com.nexustools.knode.ast.c.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Declaration node in the C23 compiler AST.
 */
sealed class CDecl {
    abstract val range: TextRange

    data class Param(
        val name: String?,
        val type: CTypeRef,
        val range: TextRange
    )

    data class Field(
        val name: String?,
        val type: CTypeRef,
        val bitWidth: CExpr? = null,
        val range: TextRange
    )

    data class EnumConstant(
        val name: String,
        val value: CExpr? = null,
        val range: TextRange
    )

    data class FunctionDecl(
        val name: String,
        val returnType: CTypeRef,
        val params: List<Param>,
        val isVariadic: Boolean = false,
        val storageClass: String? = null,
        val isInline: Boolean = false,
        val body: CStmt.Compound? = null,
        val selectionRange: TextRange,
        override val range: TextRange
    ) : CDecl()

    data class VarDecl(
        val name: String,
        val type: CTypeRef,
        val initializer: CExpr? = null,
        val storageClass: String? = null,
        val selectionRange: TextRange,
        override val range: TextRange
    ) : CDecl()

    data class StructDecl(
        val name: String?,
        val fields: List<Field>,
        val isComplete: Boolean,
        val selectionRange: TextRange,
        override val range: TextRange
    ) : CDecl()

    data class UnionDecl(
        val name: String?,
        val fields: List<Field>,
        val isComplete: Boolean,
        val selectionRange: TextRange,
        override val range: TextRange
    ) : CDecl()

    data class EnumDecl(
        val name: String?,
        val constants: List<EnumConstant>,
        val isComplete: Boolean,
        val selectionRange: TextRange,
        override val range: TextRange
    ) : CDecl()

    data class TypedefDecl(
        val name: String,
        val target: CTypeRef,
        val selectionRange: TextRange,
        override val range: TextRange
    ) : CDecl()

    data class StaticAssertDecl(
        val condition: CExpr,
        val message: String? = null,
        override val range: TextRange
    ) : CDecl()
}
