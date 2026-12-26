package com.nexustools.knode.ast.csharp.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Compiler AST representation of a C# 13 declaration.
 */
sealed interface CsDecl {
    val range: TextRange

    data class AttributeSpec(
        val target: String?,
        val type: CsTypeRef,
        val arguments: List<CsExpr.Argument>,
        override val range: TextRange
    ) : CsDecl

    data class TypeParamDecl(
        val variance: String?,
        val name: String,
        val attributes: List<AttributeSpec> = emptyList(),
        val constraints: List<String> = emptyList(),
        override val range: TextRange
    ) : CsDecl

    data class ParameterDecl(
        val attributes: List<AttributeSpec> = emptyList(),
        val modifiers: List<String> = emptyList(),
        val type: CsTypeRef,
        val name: String,
        val defaultValue: CsExpr? = null,
        val range: TextRange
    )

    data class UsingDirective(
        val isGlobal: Boolean,
        val isStatic: Boolean,
        val alias: String?,
        val target: String,
        override val range: TextRange
    ) : CsDecl

    data class NamespaceDecl(
        val name: String,
        val isFileScoped: Boolean,
        val usings: List<UsingDirective>,
        val members: List<CsDecl>,
        override val range: TextRange
    ) : CsDecl

    data class TypeDecl(
        val kind: TypeKind,
        val name: String,
        val attributes: List<AttributeSpec>,
        val modifiers: List<String>,
        val typeParameters: List<TypeParamDecl>,
        val primaryConstructorParams: List<ParameterDecl>,
        val baseTypes: List<CsTypeRef>,
        val members: List<CsDecl>,
        override val range: TextRange,
        val nameRange: TextRange,
        val docComment: String? = null
    ) : CsDecl

    enum class TypeKind {
        CLASS,
        STRUCT,
        INTERFACE,
        RECORD,
        RECORD_STRUCT
    }

    data class EnumMember(
        val attributes: List<AttributeSpec>,
        val name: String,
        val value: CsExpr?,
        val range: TextRange
    )

    data class EnumDecl(
        val name: String,
        val attributes: List<AttributeSpec>,
        val modifiers: List<String>,
        val underlyingType: CsTypeRef?,
        val members: List<EnumMember>,
        override val range: TextRange,
        val nameRange: TextRange,
        val docComment: String? = null
    ) : CsDecl

    data class DelegateDecl(
        val name: String,
        val attributes: List<AttributeSpec>,
        val modifiers: List<String>,
        val returnType: CsTypeRef,
        val typeParameters: List<TypeParamDecl>,
        val parameters: List<ParameterDecl>,
        override val range: TextRange,
        val nameRange: TextRange,
        val docComment: String? = null
    ) : CsDecl

    data class MethodDecl(
        val name: String,
        val attributes: List<AttributeSpec>,
        val modifiers: List<String>,
        val returnType: CsTypeRef,
        val explicitInterface: CsTypeRef?,
        val typeParameters: List<TypeParamDecl>,
        val parameters: List<ParameterDecl>,
        val body: CsStmt.Block?,
        val expressionBody: CsExpr?,
        override val range: TextRange,
        val nameRange: TextRange,
        val docComment: String? = null
    ) : CsDecl

    data class ConstructorDecl(
        val name: String,
        val attributes: List<AttributeSpec>,
        val modifiers: List<String>,
        val parameters: List<ParameterDecl>,
        val initializerKind: String?,
        val initializerArgs: List<CsExpr.Argument>,
        val body: CsStmt.Block?,
        val expressionBody: CsExpr?,
        override val range: TextRange,
        val nameRange: TextRange,
        val docComment: String? = null
    ) : CsDecl

    data class AccessorDecl(
        val kind: String,
        val modifiers: List<String>,
        val body: CsStmt.Block?,
        val expressionBody: CsExpr?,
        val range: TextRange
    )

    data class PropertyDecl(
        val name: String,
        val attributes: List<AttributeSpec>,
        val modifiers: List<String>,
        val type: CsTypeRef,
        val explicitInterface: CsTypeRef?,
        val accessors: List<AccessorDecl>,
        val expressionBody: CsExpr?,
        val initializer: CsExpr?,
        override val range: TextRange,
        val nameRange: TextRange,
        val docComment: String? = null
    ) : CsDecl

    data class IndexerDecl(
        val attributes: List<AttributeSpec>,
        val modifiers: List<String>,
        val type: CsTypeRef,
        val explicitInterface: CsTypeRef?,
        val parameters: List<ParameterDecl>,
        val accessors: List<AccessorDecl>,
        val expressionBody: CsExpr?,
        override val range: TextRange
    ) : CsDecl

    data class EventDecl(
        val name: String,
        val attributes: List<AttributeSpec>,
        val modifiers: List<String>,
        val type: CsTypeRef,
        val accessors: List<AccessorDecl>,
        override val range: TextRange,
        val nameRange: TextRange
    ) : CsDecl

    data class FieldDeclarator(
        val name: String,
        val initializer: CsExpr?,
        val range: TextRange
    )

    data class FieldDecl(
        val attributes: List<AttributeSpec>,
        val modifiers: List<String>,
        val type: CsTypeRef,
        val declarators: List<FieldDeclarator>,
        override val range: TextRange,
        val docComment: String? = null
    ) : CsDecl

    data class OperatorDecl(
        val operatorSymbol: String,
        val attributes: List<AttributeSpec>,
        val modifiers: List<String>,
        val returnType: CsTypeRef,
        val isImplicit: Boolean,
        val isExplicit: Boolean,
        val parameters: List<ParameterDecl>,
        val body: CsStmt.Block?,
        val expressionBody: CsExpr?,
        override val range: TextRange
    ) : CsDecl

    data class Error(
        val text: String,
        override val range: TextRange
    ) : CsDecl
}
