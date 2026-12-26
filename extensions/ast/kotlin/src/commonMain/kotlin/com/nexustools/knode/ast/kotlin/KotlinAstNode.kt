package com.nexustools.knode.ast.kotlin

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced by [KotlinAstLanguagePlugin] for Kotlin 2.5, `.kts`, and GenericUI DSL.
 */
sealed interface KotlinAstNode : AstNode {
    fun shiftRange(delta: Int): KotlinAstNode

    data class PackageDecl(
        val fqName: String,
        val selectionRange: TextRange,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PACKAGE
    ) : KotlinAstNode {
        override fun shiftRange(delta: Int): PackageDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ImportDecl(
        val fqName: String,
        val alias: String? = null,
        val isWildcard: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : KotlinAstNode {
        override fun shiftRange(delta: Int): ImportDecl =
            if (delta == 0) this else copy(range = TextRange.of(range.start + delta, range.end + delta))
    }

    data class TypeAliasDecl(
        val name: String,
        val selectionRange: TextRange,
        val typeParameters: List<String> = emptyList(),
        val aliasedType: String,
        val modifiers: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.TYPE_ALIAS
    ) : KotlinAstNode {
        override fun shiftRange(delta: Int): TypeAliasDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ParameterDecl(
        val name: String,
        val typeText: String? = null,
        val isVal: Boolean = false,
        val isVar: Boolean = false,
        val isVararg: Boolean = false,
        val hasDefault: Boolean = false,
        val selectionRange: TextRange,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PARAMETER
    ) : KotlinAstNode {
        override fun shiftRange(delta: Int): ParameterDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ClassDecl(
        val name: String,
        val selectionRange: TextRange,
        val classKind: String, // "class", "data class", "sealed class", "value class", "enum class", "interface", "object", "companion object"
        val typeParameters: List<String> = emptyList(),
        val primaryParameters: List<ParameterDecl> = emptyList(),
        val superTypes: List<String> = emptyList(),
        val members: List<KotlinAstNode> = emptyList(),
        val modifiers: List<String> = emptyList(),
        val annotations: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = when {
            classKind.contains("interface") -> AstNodeKind.INTERFACE
            classKind.contains("enum") -> AstNodeKind.ENUM
            else -> AstNodeKind.CLASS
        }
    ) : KotlinAstNode {
        override fun shiftRange(delta: Int): ClassDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                primaryParameters = primaryParameters.map { it.shiftRange(delta) },
                members = members.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class FunctionDecl(
        val name: String,
        val selectionRange: TextRange,
        val receiverType: String? = null,
        val typeParameters: List<String> = emptyList(),
        val parameters: List<ParameterDecl> = emptyList(),
        val returnType: String? = null,
        val body: BlockStmt? = null,
        val modifiers: List<String> = emptyList(),
        val annotations: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.FUNCTION
    ) : KotlinAstNode {
        override fun shiftRange(delta: Int): FunctionDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                parameters = parameters.map { it.shiftRange(delta) },
                body = body?.shiftRange(delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class PropertyDecl(
        val name: String,
        val selectionRange: TextRange,
        val isVar: Boolean = false,
        val receiverType: String? = null,
        val typeText: String? = null,
        val isDelegated: Boolean = false,
        val modifiers: List<String> = emptyList(),
        val annotations: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.PROPERTY
    ) : KotlinAstNode {
        override fun shiftRange(delta: Int): PropertyDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ConstructorDecl(
        val parameters: List<ParameterDecl>,
        val body: BlockStmt?,
        val modifiers: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.CONSTRUCTOR
    ) : KotlinAstNode {
        override fun shiftRange(delta: Int): ConstructorDecl =
            if (delta == 0) this else copy(
                parameters = parameters.map { it.shiftRange(delta) },
                body = body?.shiftRange(delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class DslBlockNode(
        val calleeName: String,
        val selectionRange: TextRange,
        val children: List<KotlinAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPRESSION
    ) : KotlinAstNode {
        override fun shiftRange(delta: Int): DslBlockNode =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                children = children.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class BlockStmt(
        val statements: List<KotlinAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : KotlinAstNode {
        override fun shiftRange(delta: Int): BlockStmt =
            if (delta == 0) this else copy(
                statements = statements.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class StatementNode(
        val statementType: String,
        val children: List<KotlinAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : KotlinAstNode {
        override fun shiftRange(delta: Int): StatementNode =
            if (delta == 0) this else copy(
                children = children.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ExpressionNode(
        val expressionType: String,
        val children: List<KotlinAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPRESSION
    ) : KotlinAstNode {
        override fun shiftRange(delta: Int): ExpressionNode =
            if (delta == 0) this else copy(
                children = children.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class CommentNode(
        val isDocComment: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.COMMENT
    ) : KotlinAstNode {
        override fun shiftRange(delta: Int): CommentNode =
            if (delta == 0) this else copy(range = TextRange.of(range.start + delta, range.end + delta))
    }

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : KotlinAstNode {
        override fun shiftRange(delta: Int): ErrorNode =
            if (delta == 0) this else copy(range = TextRange.of(range.start + delta, range.end + delta))
    }
}
