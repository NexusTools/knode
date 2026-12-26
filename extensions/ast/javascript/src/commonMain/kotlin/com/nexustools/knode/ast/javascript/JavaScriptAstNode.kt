package com.nexustools.knode.ast.javascript

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced by [JavaScriptAstLanguagePlugin].
 */
sealed interface JavaScriptAstNode : AstNode {
    fun shiftRange(delta: Int): JavaScriptAstNode

    data class ImportSpecifier(
        val importedName: String,
        val localName: String,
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
        val isCommonJsRequire: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : JavaScriptAstNode {
        override fun shiftRange(delta: Int): ImportDecl =
            if (delta == 0) this else copy(
                namedSpecifiers = namedSpecifiers.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ExportDecl(
        val exportedNames: List<String>,
        val isDefault: Boolean = false,
        val sourceSpecifier: String? = null,
        val declaration: JavaScriptAstNode? = null,
        val isCommonJsExport: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPORT
    ) : JavaScriptAstNode {
        override fun shiftRange(delta: Int): ExportDecl =
            if (delta == 0) this else copy(
                declaration = declaration?.shiftRange(delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ParameterDecl(
        val name: String,
        val isRest: Boolean = false,
        val hasDefault: Boolean = false,
        val selectionRange: TextRange,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PARAMETER
    ) : JavaScriptAstNode {
        override fun shiftRange(delta: Int): ParameterDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class FunctionDecl(
        val name: String,
        val selectionRange: TextRange,
        val parameters: List<ParameterDecl>,
        val body: BlockStmt?,
        val isAsync: Boolean = false,
        val isGenerator: Boolean = false,
        val isArrow: Boolean = false,
        val decorators: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.FUNCTION
    ) : JavaScriptAstNode {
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
        val parameters: List<ParameterDecl>,
        val body: BlockStmt?,
        val isStatic: Boolean = false,
        val isAsync: Boolean = false,
        val isGenerator: Boolean = false,
        val isPrivate: Boolean = false,
        val isGetter: Boolean = false,
        val isSetter: Boolean = false,
        val isConstructor: Boolean = false,
        val decorators: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = if (isConstructor) AstNodeKind.CONSTRUCTOR else AstNodeKind.METHOD
    ) : JavaScriptAstNode {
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
        val isStatic: Boolean = false,
        val isPrivate: Boolean = false,
        val hasInitializer: Boolean = false,
        val decorators: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : JavaScriptAstNode {
        override fun shiftRange(delta: Int): FieldDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ClassDecl(
        val name: String,
        val selectionRange: TextRange,
        val superClass: String? = null,
        val members: List<JavaScriptAstNode> = emptyList(),
        val decorators: List<String> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.CLASS
    ) : JavaScriptAstNode {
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
        val selectionRange: TextRange,
        val isConstant: Boolean = declarationKind == "const",
        val initializerFunction: FunctionDecl? = null,
        override val range: TextRange,
        override val kind: String = AstNodeKind.VARIABLE
    ) : JavaScriptAstNode {
        override fun shiftRange(delta: Int): VariableDecl =
            if (delta == 0) this else copy(
                selectionRange = TextRange.of(selectionRange.start + delta, selectionRange.end + delta),
                initializerFunction = initializerFunction?.shiftRange(delta),
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class BlockStmt(
        val statements: List<JavaScriptAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : JavaScriptAstNode {
        override fun shiftRange(delta: Int): BlockStmt =
            if (delta == 0) this else copy(
                statements = statements.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class JsxElementNode(
        val tagName: String,
        val isSelfClosing: Boolean,
        val children: List<JavaScriptAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPRESSION
    ) : JavaScriptAstNode {
        override fun shiftRange(delta: Int): JsxElementNode =
            if (delta == 0) this else copy(
                children = children.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class StatementNode(
        val statementType: String,
        val children: List<JavaScriptAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : JavaScriptAstNode {
        override fun shiftRange(delta: Int): StatementNode =
            if (delta == 0) this else copy(
                children = children.map { it.shiftRange(delta) },
                range = TextRange.of(range.start + delta, range.end + delta)
            )
    }

    data class ExpressionNode(
        val expressionType: String,
        val children: List<JavaScriptAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPRESSION
    ) : JavaScriptAstNode {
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
    ) : JavaScriptAstNode {
        override fun shiftRange(delta: Int): CommentNode =
            if (delta == 0) this else copy(range = TextRange.of(range.start + delta, range.end + delta))
    }

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : JavaScriptAstNode {
        override fun shiftRange(delta: Int): ErrorNode =
            if (delta == 0) this else copy(range = TextRange.of(range.start + delta, range.end + delta))
    }
}
