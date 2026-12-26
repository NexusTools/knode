package com.nexustools.knode.ast.python

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced by the Python 3.13 parser.
 */
sealed class PythonAstNode : AstNode {

    data class Decorator(
        val name: String,
        val expressionText: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPRESSION
    ) : PythonAstNode()

    data class TypeParameter(
        val name: String,
        val paramKind: String,
        val bound: String? = null,
        val defaultType: String? = null,
        override val range: TextRange,
        override val kind: String = AstNodeKind.TYPE_REF
    ) : PythonAstNode()

    data class Parameter(
        val name: String,
        val nameRange: TextRange,
        val typeAnnotation: String? = null,
        val defaultValue: String? = null,
        val isVarArg: Boolean = false,
        val isKwArg: Boolean = false,
        val isPosOnlyMarker: Boolean = false,
        val isKwOnlyMarker: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PARAMETER
    ) : PythonAstNode()

    data class Block(
        val statements: List<PythonAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : PythonAstNode()

    data class FunctionDef(
        val name: String,
        val nameRange: TextRange,
        val isAsync: Boolean,
        val decorators: List<Decorator>,
        val typeParams: List<TypeParameter>,
        val parameters: List<Parameter>,
        val returnType: String?,
        val body: Block,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FUNCTION
    ) : PythonAstNode()

    data class ClassDef(
        val name: String,
        val nameRange: TextRange,
        val decorators: List<Decorator>,
        val typeParams: List<TypeParameter>,
        val bases: List<String>,
        val body: Block,
        override val range: TextRange,
        override val kind: String = AstNodeKind.CLASS
    ) : PythonAstNode()

    data class TypeAlias(
        val name: String,
        val nameRange: TextRange,
        val typeParams: List<TypeParameter>,
        val valueText: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.TYPE_ALIAS
    ) : PythonAstNode()

    data class ImportedName(
        val name: String,
        val alias: String? = null,
        val range: TextRange
    )

    data class ImportStmt(
        val module: String,
        val isFromImport: Boolean,
        val relativeDots: Int,
        val names: List<ImportedName>,
        val isWildcard: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : PythonAstNode()

    data class CaseClause(
        val patternText: String,
        val guardText: String?,
        val body: Block,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : PythonAstNode()

    data class MatchStmt(
        val subjectText: String,
        val cases: List<CaseClause>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : PythonAstNode()

    data class ControlStmt(
        val keyword: String,
        val headerText: String,
        val body: Block,
        val branches: List<ControlStmt> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : PythonAstNode()

    data class AssignmentStmt(
        val targetName: String,
        val targetRange: TextRange,
        val typeAnnotation: String?,
        val operatorText: String,
        val valueText: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.VARIABLE
    ) : PythonAstNode()

    data class SimpleStmt(
        val statementKind: String,
        val text: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : PythonAstNode()

    data class CommentNode(
        val text: String,
        val isDoc: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.COMMENT
    ) : PythonAstNode()

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : PythonAstNode()
}
