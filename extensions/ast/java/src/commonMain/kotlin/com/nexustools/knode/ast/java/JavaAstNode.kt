package com.nexustools.knode.ast.java

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced by [JavaAstLanguagePlugin] for Java 25.
 */
sealed interface JavaAstNode : AstNode {
    fun shiftRange(delta: Int): JavaAstNode

    data class PackageDecl(
        val fqName: String,
        val selectionRange: TextRange,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PACKAGE
    ) : JavaAstNode {
        override fun shiftRange(delta: Int): PackageDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ImportDecl(
        val fqName: String,
        val isStatic: Boolean = false,
        val isWildcard: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : JavaAstNode {
        override fun shiftRange(delta: Int): ImportDecl =
            if (delta == 0) this else copy(range = TextRange.of(range.start + delta, range.end + delta))
    }

    data class ModuleDecl(
        val name: String,
        val isOpen: Boolean = false,
        val requiresModules: List<String> = emptyList(),
        val exportsPackages: List<String> = emptyList(),
        val opensPackages: List<String> = emptyList(),
        val usesServices: List<String> = emptyList(),
        val providesServices: List<String> = emptyList(),
        val selectionRange: TextRange,
        override val range: TextRange,
        override val kind: String = AstNodeKind.MODULE
    ) : JavaAstNode {
        override fun shiftRange(delta: Int): ModuleDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ParameterDecl(
        val name: String,
        val typeText: String,
        val isVarargs: Boolean = false,
        val isFinal: Boolean = false,
        val selectionRange: TextRange,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PARAMETER
    ) : JavaAstNode {
        override fun shiftRange(delta: Int): ParameterDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ClassDecl(
        val name: String,
        val selectionRange: TextRange,
        val typeParameters: List<String> = emptyList(),
        val superClass: String? = null,
        val implementsTypes: List<String> = emptyList(),
        val permitsTypes: List<String> = emptyList(),
        val members: List<JavaAstNode> = emptyList(),
        val modifiers: List<String> = emptyList(),
        val annotations: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.CLASS
    ) : JavaAstNode {
        override fun shiftRange(delta: Int): ClassDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                members = members.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class InterfaceDecl(
        val name: String,
        val selectionRange: TextRange,
        val isAnnotationType: Boolean = false,
        val typeParameters: List<String> = emptyList(),
        val extendsTypes: List<String> = emptyList(),
        val permitsTypes: List<String> = emptyList(),
        val members: List<JavaAstNode> = emptyList(),
        val modifiers: List<String> = emptyList(),
        val annotations: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.INTERFACE
    ) : JavaAstNode {
        override fun shiftRange(delta: Int): InterfaceDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                members = members.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class RecordDecl(
        val name: String,
        val selectionRange: TextRange,
        val typeParameters: List<String> = emptyList(),
        val components: List<ParameterDecl> = emptyList(),
        val implementsTypes: List<String> = emptyList(),
        val members: List<JavaAstNode> = emptyList(),
        val modifiers: List<String> = emptyList(),
        val annotations: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.STRUCT
    ) : JavaAstNode {
        override fun shiftRange(delta: Int): RecordDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                components = components.map { it.shiftRange(delta) },
                members = members.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class EnumDecl(
        val name: String,
        val selectionRange: TextRange,
        val implementsTypes: List<String> = emptyList(),
        val constants: List<String> = emptyList(),
        val members: List<JavaAstNode> = emptyList(),
        val modifiers: List<String> = emptyList(),
        val annotations: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.ENUM
    ) : JavaAstNode {
        override fun shiftRange(delta: Int): EnumDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                members = members.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class MethodDecl(
        val name: String,
        val selectionRange: TextRange,
        val typeParameters: List<String> = emptyList(),
        val parameters: List<ParameterDecl> = emptyList(),
        val returnType: String,
        val throwsTypes: List<String> = emptyList(),
        val body: BlockStmt? = null,
        val modifiers: List<String> = emptyList(),
        val annotations: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.METHOD
    ) : JavaAstNode {
        override fun shiftRange(delta: Int): MethodDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                parameters = parameters.map { it.shiftRange(delta) },
                body = body?.shiftRange(delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ConstructorDecl(
        val name: String,
        val selectionRange: TextRange,
        val parameters: List<ParameterDecl> = emptyList(),
        val isCompact: Boolean = false,
        val body: BlockStmt? = null,
        val modifiers: List<String> = emptyList(),
        val annotations: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.CONSTRUCTOR
    ) : JavaAstNode {
        override fun shiftRange(delta: Int): ConstructorDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                parameters = parameters.map { it.shiftRange(delta) },
                body = body?.shiftRange(delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class FieldDecl(
        val names: List<String>,
        val typeText: String,
        val selectionRange: TextRange,
        val modifiers: List<String> = emptyList(),
        val annotations: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : JavaAstNode {
        override fun shiftRange(delta: Int): FieldDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class BlockStmt(
        val statements: List<JavaAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : JavaAstNode {
        override fun shiftRange(delta: Int): BlockStmt =
            if (delta == 0) this else copy(
                statements = statements.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class StatementNode(
        val statementType: String,
        val children: List<JavaAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : JavaAstNode {
        override fun shiftRange(delta: Int): StatementNode =
            if (delta == 0) this else copy(
                children = children.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ExpressionNode(
        val expressionType: String,
        val children: List<JavaAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPRESSION
    ) : JavaAstNode {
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
    ) : JavaAstNode {
        override fun shiftRange(delta: Int): CommentNode =
            if (delta == 0) this else copy(range = TextRange.of(range.start + delta, range.end + delta))
    }

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : JavaAstNode {
        override fun shiftRange(delta: Int): ErrorNode =
            if (delta == 0) this else copy(range = TextRange.of(range.start + delta, range.end + delta))
    }
}
