package com.nexustools.knode.ast.swift

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced by [SwiftAstLanguagePlugin] for Swift 6.
 */
sealed interface SwiftAstNode : AstNode {
    fun shiftRange(delta: Int): SwiftAstNode

    data class ImportDecl(
        val moduleName: String,
        val importKind: String? = null,
        val attributes: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : SwiftAstNode {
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
    ) : SwiftAstNode {
        override fun shiftRange(delta: Int): TypeAliasDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ParameterDecl(
        val externalLabel: String? = null,
        val internalName: String,
        val typeText: String? = null,
        val isInout: Boolean = false,
        val isVariadic: Boolean = false,
        val hasDefault: Boolean = false,
        val selectionRange: TextRange,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PARAMETER
    ) : SwiftAstNode {
        override fun shiftRange(delta: Int): ParameterDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class TypeDecl(
        val name: String,
        val selectionRange: TextRange,
        val declKind: String, // "actor", "struct", "class", "enum", "protocol", "extension"
        val typeParameters: List<String> = emptyList(),
        val inheritedTypes: List<String> = emptyList(),
        val members: List<SwiftAstNode> = emptyList(),
        val modifiers: List<String> = emptyList(),
        val attributes: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = when (declKind) {
            "struct" -> AstNodeKind.STRUCT
            "enum" -> AstNodeKind.ENUM
            "protocol" -> AstNodeKind.PROTOCOL
            else -> AstNodeKind.CLASS
        }
    ) : SwiftAstNode {
        override fun shiftRange(delta: Int): TypeDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                members = members.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class EnumCaseDecl(
        val name: String,
        val selectionRange: TextRange,
        val associatedValues: List<String> = emptyList(),
        val isIndirect: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : SwiftAstNode {
        override fun shiftRange(delta: Int): EnumCaseDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class FunctionDecl(
        val name: String,
        val selectionRange: TextRange,
        val typeParameters: List<String> = emptyList(),
        val parameters: List<ParameterDecl> = emptyList(),
        val returnType: String? = null,
        val isAsync: Boolean = false,
        val throwsType: String? = null,
        val body: BlockStmt? = null,
        val modifiers: List<String> = emptyList(),
        val attributes: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.FUNCTION
    ) : SwiftAstNode {
        override fun shiftRange(delta: Int): FunctionDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                parameters = parameters.map { it.shiftRange(delta) },
                body = body?.shiftRange(delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class InitializerDecl(
        val parameters: List<ParameterDecl> = emptyList(),
        val isFailable: Boolean = false,
        val isAsync: Boolean = false,
        val throwsType: String? = null,
        val body: BlockStmt? = null,
        val modifiers: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.CONSTRUCTOR
    ) : SwiftAstNode {
        override fun shiftRange(delta: Int): InitializerDecl =
            if (delta == 0) this else copy(
                parameters = parameters.map { it.shiftRange(delta) },
                body = body?.shiftRange(delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class PropertyDecl(
        val name: String,
        val selectionRange: TextRange,
        val isVar: Boolean = false,
        val typeText: String? = null,
        val accessors: List<String> = emptyList(),
        val modifiers: List<String> = emptyList(),
        val attributes: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.PROPERTY
    ) : SwiftAstNode {
        override fun shiftRange(delta: Int): PropertyDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ResultBuilderBlockNode(
        val calleeName: String,
        val selectionRange: TextRange,
        val children: List<SwiftAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPRESSION
    ) : SwiftAstNode {
        override fun shiftRange(delta: Int): ResultBuilderBlockNode =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                children = children.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class BlockStmt(
        val statements: List<SwiftAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : SwiftAstNode {
        override fun shiftRange(delta: Int): BlockStmt =
            if (delta == 0) this else copy(
                statements = statements.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class StatementNode(
        val statementType: String,
        val children: List<SwiftAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : SwiftAstNode {
        override fun shiftRange(delta: Int): StatementNode =
            if (delta == 0) this else copy(
                children = children.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ExpressionNode(
        val expressionType: String,
        val children: List<SwiftAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPRESSION
    ) : SwiftAstNode {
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
    ) : SwiftAstNode {
        override fun shiftRange(delta: Int): CommentNode =
            if (delta == 0) this else copy(range = TextRange.of(range.start + delta, range.end + delta))
    }

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : SwiftAstNode {
        override fun shiftRange(delta: Int): ErrorNode =
            if (delta == 0) this else copy(range = TextRange.of(range.start + delta, range.end + delta))
    }
}
