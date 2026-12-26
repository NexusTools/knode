package com.nexustools.knode.ast.csharp

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced by the C# 13 parser.
 */
sealed class CSharpAstNode : AstNode {

    data class PreprocessorDirective(
        val directive: String,
        val argumentText: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : CSharpAstNode()

    data class UsingDirective(
        val namespaceOrTarget: String,
        val alias: String?,
        val isGlobal: Boolean,
        val isStatic: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : CSharpAstNode()

    data class NamespaceDecl(
        val name: String,
        val nameRange: TextRange,
        val isFileScoped: Boolean,
        val members: List<CSharpAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.NAMESPACE
    ) : CSharpAstNode()

    data class Parameter(
        val name: String,
        val nameRange: TextRange,
        val typeText: String,
        val modifiers: List<String>,
        val defaultValue: String?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PARAMETER
    ) : CSharpAstNode()

    data class BlockStmt(
        val statements: List<CSharpAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : CSharpAstNode()

    data class TypeDecl(
        val name: String,
        val nameRange: TextRange,
        val typeKind: String,
        val modifiers: List<String>,
        val attributes: List<String>,
        val typeParameters: String?,
        val primaryConstructorParams: List<Parameter>,
        val baseTypes: List<String>,
        val members: List<CSharpAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.CLASS
    ) : CSharpAstNode()

    data class EnumMember(
        val name: String,
        val nameRange: TextRange,
        val valueText: String?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : CSharpAstNode()

    data class EnumDecl(
        val name: String,
        val nameRange: TextRange,
        val modifiers: List<String>,
        val attributes: List<String>,
        val underlyingType: String?,
        val members: List<EnumMember>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ENUM
    ) : CSharpAstNode()

    data class PropertyDecl(
        val name: String,
        val nameRange: TextRange,
        val typeText: String,
        val modifiers: List<String>,
        val attributes: List<String>,
        val accessors: List<String>,
        val isExpressionBodied: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PROPERTY
    ) : CSharpAstNode()

    data class MethodDecl(
        val name: String,
        val nameRange: TextRange,
        val returnType: String,
        val modifiers: List<String>,
        val attributes: List<String>,
        val typeParameters: String?,
        val parameters: List<Parameter>,
        val isConstructor: Boolean,
        val isAsync: Boolean,
        val body: BlockStmt?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.METHOD
    ) : CSharpAstNode()

    data class FieldDecl(
        val name: String,
        val nameRange: TextRange,
        val typeText: String,
        val modifiers: List<String>,
        val attributes: List<String>,
        val isConstant: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : CSharpAstNode()

    data class Statement(
        val statementKind: String,
        val text: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : CSharpAstNode()

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : CSharpAstNode()
}
