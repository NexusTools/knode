package com.nexustools.knode.ast.cpp

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced by the C++23 parser.
 */
sealed class CppAstNode : AstNode {

    data class PreprocessorDirective(
        val directive: String,
        val headerPath: String? = null,
        val bodyText: String = "",
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : CppAstNode()

    data class MacroDefinition(
        val name: String,
        val nameRange: TextRange,
        val parameters: List<String>?,
        val isFunctionLike: Boolean,
        val bodyText: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.VARIABLE
    ) : CppAstNode()

    data class ModuleDecl(
        val moduleName: String,
        val nameRange: TextRange,
        val isExported: Boolean,
        val isGlobalFragment: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.MODULE
    ) : CppAstNode()

    data class ImportDecl(
        val specifier: String,
        val isExported: Boolean,
        val isHeaderUnit: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : CppAstNode()

    data class NamespaceDecl(
        val name: String,
        val nameRange: TextRange,
        val isInline: Boolean,
        val members: List<CppAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.NAMESPACE
    ) : CppAstNode()

    data class ConceptDecl(
        val name: String,
        val nameRange: TextRange,
        val templateParams: String?,
        val constraintExpr: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.INTERFACE
    ) : CppAstNode()

    data class UsingAliasDecl(
        val name: String,
        val nameRange: TextRange,
        val targetText: String,
        val isNamespaceUsing: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.TYPE_ALIAS
    ) : CppAstNode()

    data class Parameter(
        val name: String?,
        val nameRange: TextRange?,
        val typeText: String,
        val defaultValue: String? = null,
        val isVariadic: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PARAMETER
    ) : CppAstNode()

    data class ClassDecl(
        val name: String?,
        val nameRange: TextRange?,
        val classKey: String,
        val templateParams: String?,
        val baseClauses: List<String>,
        val attributes: List<String>,
        val isExported: Boolean,
        val members: List<CppAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.CLASS
    ) : CppAstNode()

    data class EnumMember(
        val name: String,
        val nameRange: TextRange,
        val valueText: String?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : CppAstNode()

    data class EnumDecl(
        val name: String?,
        val nameRange: TextRange?,
        val isScoped: Boolean,
        val underlyingType: String?,
        val members: List<EnumMember>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ENUM
    ) : CppAstNode()

    data class BlockStmt(
        val statements: List<CppAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : CppAstNode()

    data class FunctionDecl(
        val name: String,
        val nameRange: TextRange,
        val returnType: String,
        val templateParams: String?,
        val parameters: List<Parameter>,
        val qualifiers: List<String>,
        val attributes: List<String>,
        val requiresClause: String?,
        val isConstructor: Boolean,
        val isDestructor: Boolean,
        val isOperator: Boolean,
        val isExported: Boolean,
        val body: BlockStmt?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FUNCTION
    ) : CppAstNode()

    data class VariableDecl(
        val name: String,
        val nameRange: TextRange,
        val typeText: String,
        val initializerText: String?,
        val isExported: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.VARIABLE
    ) : CppAstNode()

    data class Statement(
        val statementKind: String,
        val text: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : CppAstNode()

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : CppAstNode()
}
