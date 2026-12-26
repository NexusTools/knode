package com.nexustools.knode.ast.cpp.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Declaration node in the C++23 compiler AST.
 */
sealed class CppDecl {
    abstract val range: TextRange

    data class Param(
        val name: String?,
        val type: CppTypeRef,
        val defaultValue: CppExpr? = null,
        val range: TextRange
    )

    data class BaseClass(
        val access: String,
        val isVirtual: Boolean,
        val type: CppTypeRef,
        val range: TextRange
    )

    data class EnumConstant(
        val name: String,
        val value: CppExpr? = null,
        val range: TextRange
    )

    data class NamespaceDecl(
        val name: String?,
        val isInline: Boolean,
        val declarations: List<CppDecl>,
        val selectionRange: TextRange,
        override val range: TextRange
    ) : CppDecl()

    data class UsingDecl(
        val text: String,
        val isNamespace: Boolean,
        override val range: TextRange
    ) : CppDecl()

    data class ClassDecl(
        val name: String?,
        val isStruct: Boolean,
        val isFinal: Boolean,
        val bases: List<BaseClass>,
        val members: List<CppDecl>,
        val selectionRange: TextRange,
        override val range: TextRange
    ) : CppDecl()

    data class FunctionDecl(
        val name: String,
        val returnType: CppTypeRef?,
        val params: List<Param>,
        val isVariadic: Boolean = false,
        val isVirtual: Boolean = false,
        val isOverride: Boolean = false,
        val isFinal: Boolean = false,
        val isConst: Boolean = false,
        val isNoexcept: Boolean = false,
        val isStatic: Boolean = false,
        val isConstructor: Boolean = false,
        val isDestructor: Boolean = false,
        val isOperator: Boolean = false,
        val access: String = "public",
        val body: CppStmt.Compound? = null,
        val selectionRange: TextRange,
        override val range: TextRange
    ) : CppDecl()

    data class TemplateDecl(
        val parameters: List<String>,
        val declaration: CppDecl,
        override val range: TextRange
    ) : CppDecl()

    data class EnumDecl(
        val name: String?,
        val isScoped: Boolean,
        val underlyingType: CppTypeRef? = null,
        val constants: List<EnumConstant>,
        val selectionRange: TextRange,
        override val range: TextRange
    ) : CppDecl()

    data class VarDecl(
        val name: String,
        val type: CppTypeRef,
        val initializer: CppExpr? = null,
        val isStatic: Boolean = false,
        val isConstexpr: Boolean = false,
        val access: String = "public",
        val selectionRange: TextRange,
        override val range: TextRange
    ) : CppDecl()

    data class ExternLinkageDecl(
        val linkage: String,
        val declarations: List<CppDecl>,
        override val range: TextRange
    ) : CppDecl()

    data class StaticAssertDecl(
        val condition: CppExpr,
        val message: String? = null,
        override val range: TextRange
    ) : CppDecl()
}
