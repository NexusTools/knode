package com.nexustools.knode.ast.typescript

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced by [TypeScriptAstLanguagePlugin].
 */
sealed interface TypeScriptAstNode : AstNode {
    fun shiftRange(delta: Int): TypeScriptAstNode

    data class ImportSpecifier(
        val importedName: String,
        val localName: String,
        val isTypeOnly: Boolean = false,
        val range: TextRange
    ) {
        fun shiftRange(delta: Int): ImportSpecifier =
            if (delta == 0) this else copy(range = TextRange.of(range.start + delta, range.end + delta))
    }

    data class ImportDecl(
        val moduleSpecifier: String,
        val defaultBinding: String? = null,
        val namespaceBinding: String? = null,
        val namedSpecifiers: List<ImportSpecifier> = emptyList(),
        val isTypeOnly: Boolean = false,
        val isImportEquals: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): ImportDecl =
            if (delta == 0) this else copy(
                namedSpecifiers = namedSpecifiers.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ExportDecl(
        val exportedNames: List<String>,
        val isDefault: Boolean = false,
        val isTypeOnly: Boolean = false,
        val sourceSpecifier: String? = null,
        val declaration: TypeScriptAstNode? = null,
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPORT
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): ExportDecl =
            if (delta == 0) this else copy(
                declaration = declaration?.shiftRange(delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class TypeAliasDecl(
        val name: String,
        val selectionRange: TextRange,
        val typeParameters: List<String> = emptyList(),
        val aliasedTypeText: String,
        val isDeclared: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.TYPE_ALIAS
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): TypeAliasDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class InterfaceDecl(
        val name: String,
        val selectionRange: TextRange,
        val typeParameters: List<String> = emptyList(),
        val extendsTypes: List<String> = emptyList(),
        val members: List<TypeScriptAstNode> = emptyList(),
        val isDeclared: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.INTERFACE
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): InterfaceDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                members = members.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class EnumMemberDecl(
        val name: String,
        val selectionRange: TextRange,
        val hasInitializer: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): EnumMemberDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class EnumDecl(
        val name: String,
        val selectionRange: TextRange,
        val isConst: Boolean = false,
        val isDeclared: Boolean = false,
        val members: List<EnumMemberDecl> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.ENUM
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): EnumDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                members = members.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class NamespaceDecl(
        val name: String,
        val selectionRange: TextRange,
        val isModule: Boolean = false,
        val isDeclared: Boolean = false,
        val members: List<TypeScriptAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.NAMESPACE
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): NamespaceDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                members = members.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ParameterDecl(
        val name: String,
        val typeText: String? = null,
        val isOptional: Boolean = false,
        val isRest: Boolean = false,
        val visibility: String? = null,
        val isReadonly: Boolean = false,
        val selectionRange: TextRange,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PARAMETER
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): ParameterDecl =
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
        val body: BlockStmt? = null,
        val isAsync: Boolean = false,
        val isGenerator: Boolean = false,
        val isDeclared: Boolean = false,
        val decorators: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.FUNCTION
    ) : TypeScriptAstNode {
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
        val selectionRange: TextRange,
        val typeParameters: List<String> = emptyList(),
        val parameters: List<ParameterDecl> = emptyList(),
        val returnType: String? = null,
        val body: BlockStmt? = null,
        val visibility: String? = null,
        val isStatic: Boolean = false,
        val isAbstract: Boolean = false,
        val isOverride: Boolean = false,
        val isAsync: Boolean = false,
        val isConstructor: Boolean = false,
        val decorators: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = if (isConstructor) AstNodeKind.CONSTRUCTOR else AstNodeKind.METHOD
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): MethodDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                parameters = parameters.map { it.shiftRange(delta) },
                body = body?.shiftRange(delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class FieldDecl(
        val name: String,
        val selectionRange: TextRange,
        val typeText: String? = null,
        val visibility: String? = null,
        val isStatic: Boolean = false,
        val isReadonly: Boolean = false,
        val isOptional: Boolean = false,
        val isPrivateField: Boolean = false,
        val decorators: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): FieldDecl =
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
        val members: List<TypeScriptAstNode> = emptyList(),
        val isAbstract: Boolean = false,
        val isDeclared: Boolean = false,
        val decorators: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.CLASS
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): ClassDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                members = members.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class VariableDecl(
        val declarationKind: String,
        val names: List<String>,
        val typeText: String? = null,
        val selectionRange: TextRange,
        val isDeclared: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.VARIABLE
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): VariableDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class BlockStmt(
        val statements: List<TypeScriptAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): BlockStmt =
            if (delta == 0) this else copy(
                statements = statements.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class JsxElementNode(
        val tagName: String,
        val typeArguments: List<String> = emptyList(),
        val isSelfClosing: Boolean,
        val children: List<TypeScriptAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPRESSION
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): JsxElementNode =
            if (delta == 0) this else copy(
                children = children.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class StatementNode(
        val statementType: String,
        val children: List<TypeScriptAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): StatementNode =
            if (delta == 0) this else copy(
                children = children.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ExpressionNode(
        val expressionType: String,
        val children: List<TypeScriptAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPRESSION
    ) : TypeScriptAstNode {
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
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): CommentNode =
            if (delta == 0) this else copy(range = TextRange.of(range.start + delta, range.end + delta))
    }

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : TypeScriptAstNode {
        override fun shiftRange(delta: Int): ErrorNode =
            if (delta == 0) this else copy(range = TextRange.of(range.start + delta, range.end + delta))
    }
}
