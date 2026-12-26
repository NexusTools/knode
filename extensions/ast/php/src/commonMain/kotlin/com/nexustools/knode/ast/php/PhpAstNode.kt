package com.nexustools.knode.ast.php

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced by [PhpAstLanguagePlugin] for PHP 7.4-8.5 and `kphp`.
 */
sealed interface PhpAstNode : AstNode {
    fun shiftRange(delta: Int): PhpAstNode

    data class NamespaceDecl(
        val name: String,
        val canonicalKey: String,
        val selectionRange: TextRange,
        val members: List<PhpAstNode> = emptyList(),
        val isBraced: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.NAMESPACE
    ) : PhpAstNode {
        override fun shiftRange(delta: Int): NamespaceDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                members = members.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class UseDecl(
        val target: String,
        val canonicalKey: String,
        val alias: String? = null,
        val useKind: String = "class", // "class", "function", "const"
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : PhpAstNode {
        override fun shiftRange(delta: Int): UseDecl =
            if (delta == 0) this else copy(range = TextRange.of(range.start + delta, range.end + delta))
    }

    data class ParameterDecl(
        val name: String,
        val typeText: String? = null,
        val visibility: String? = null,
        val isReadonly: Boolean = false,
        val isVariadic: Boolean = false,
        val isByRef: Boolean = false,
        val hasDefault: Boolean = false,
        val attributes: List<String> = emptyList(),
        val selectionRange: TextRange,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PARAMETER
    ) : PhpAstNode {
        override fun shiftRange(delta: Int): ParameterDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class FunctionDecl(
        val name: String,
        val canonicalKey: String,
        val selectionRange: TextRange,
        val parameters: List<ParameterDecl> = emptyList(),
        val returnType: String? = null,
        val returnsByRef: Boolean = false,
        val body: BlockStmt? = null,
        val attributes: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.FUNCTION
    ) : PhpAstNode {
        override fun shiftRange(delta: Int): FunctionDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                parameters = parameters.map { it.shiftRange(delta) },
                body = body?.shiftRange(delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class MethodDecl(
        val name: String,
        val canonicalKey: String,
        val selectionRange: TextRange,
        val parameters: List<ParameterDecl> = emptyList(),
        val returnType: String? = null,
        val body: BlockStmt? = null,
        val visibility: String = "public",
        val isStatic: Boolean = false,
        val isFinal: Boolean = false,
        val isAbstract: Boolean = false,
        val isConstructor: Boolean = false,
        val attributes: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = if (isConstructor) AstNodeKind.CONSTRUCTOR else AstNodeKind.METHOD
    ) : PhpAstNode {
        override fun shiftRange(delta: Int): MethodDecl =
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
        val typeText: String? = null,
        val visibility: String = "public",
        val setVisibility: String? = null,
        val isReadonly: Boolean = false,
        val isStatic: Boolean = false,
        val hasHooks: Boolean = false,
        val hookNames: List<String> = emptyList(),
        val attributes: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.PROPERTY
    ) : PhpAstNode {
        override fun shiftRange(delta: Int): PropertyDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ConstDecl(
        val name: String,
        val canonicalKey: String,
        val selectionRange: TextRange,
        val typeText: String? = null,
        val visibility: String? = null,
        val isFinal: Boolean = false,
        val attributes: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : PhpAstNode {
        override fun shiftRange(delta: Int): ConstDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ClassDecl(
        val name: String,
        val canonicalKey: String,
        val selectionRange: TextRange,
        val superClass: String? = null,
        val implementsTypes: List<String> = emptyList(),
        val members: List<PhpAstNode> = emptyList(),
        val isAbstract: Boolean = false,
        val isFinal: Boolean = false,
        val isReadonly: Boolean = false,
        val attributes: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.CLASS
    ) : PhpAstNode {
        override fun shiftRange(delta: Int): ClassDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                members = members.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class InterfaceDecl(
        val name: String,
        val canonicalKey: String,
        val selectionRange: TextRange,
        val extendsTypes: List<String> = emptyList(),
        val members: List<PhpAstNode> = emptyList(),
        val attributes: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.INTERFACE
    ) : PhpAstNode {
        override fun shiftRange(delta: Int): InterfaceDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                members = members.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class TraitDecl(
        val name: String,
        val canonicalKey: String,
        val selectionRange: TextRange,
        val members: List<PhpAstNode> = emptyList(),
        val attributes: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.TRAIT
    ) : PhpAstNode {
        override fun shiftRange(delta: Int): TraitDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                members = members.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class EnumCaseDecl(
        val name: String,
        val selectionRange: TextRange,
        val hasValue: Boolean = false,
        val attributes: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : PhpAstNode {
        override fun shiftRange(delta: Int): EnumCaseDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class EnumDecl(
        val name: String,
        val canonicalKey: String,
        val selectionRange: TextRange,
        val backingType: String? = null,
        val implementsTypes: List<String> = emptyList(),
        val members: List<PhpAstNode> = emptyList(),
        val attributes: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.ENUM
    ) : PhpAstNode {
        override fun shiftRange(delta: Int): EnumDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                members = members.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class BlockStmt(
        val statements: List<PhpAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : PhpAstNode {
        override fun shiftRange(delta: Int): BlockStmt =
            if (delta == 0) this else copy(
                statements = statements.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class StatementNode(
        val statementType: String,
        val children: List<PhpAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : PhpAstNode {
        override fun shiftRange(delta: Int): StatementNode =
            if (delta == 0) this else copy(
                children = children.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ExpressionNode(
        val expressionType: String,
        val children: List<PhpAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPRESSION
    ) : PhpAstNode {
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
    ) : PhpAstNode {
        override fun shiftRange(delta: Int): CommentNode =
            if (delta == 0) this else copy(range = TextRange.of(range.start + delta, range.end + delta))
    }

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : PhpAstNode {
        override fun shiftRange(delta: Int): ErrorNode =
            if (delta == 0) this else copy(range = TextRange.of(range.start + delta, range.end + delta))
    }
}
