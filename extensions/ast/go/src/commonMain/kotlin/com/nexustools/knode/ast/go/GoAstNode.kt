package com.nexustools.knode.ast.go

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes for Go 1.24 declarations, types, statements, and expressions.
 */
sealed interface GoAstNode : AstNode {

    data class PackageClause(
        val name: String,
        val nameRange: TextRange,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PACKAGE
    ) : GoAstNode

    data class ImportSpec(
        val alias: String?,
        val aliasRange: TextRange?,
        val path: String,
        val pathRange: TextRange,
        val isDotImport: Boolean,
        val isBlankImport: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : GoAstNode

    data class ImportDecl(
        val specs: List<ImportSpec>,
        val isGrouped: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : GoAstNode

    data class TypeParam(
        val name: String,
        val nameRange: TextRange,
        val constraint: TypeRefNode?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.TYPE_REF
    ) : GoAstNode

    data class ParameterDecl(
        val names: List<String>,
        val nameRanges: List<TextRange>,
        val typeRef: TypeRefNode?,
        val isVariadic: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PARAMETER
    ) : GoAstNode

    data class FuncDecl(
        val name: String,
        val nameRange: TextRange,
        val receiver: ParameterDecl?,
        val typeParams: List<TypeParam>,
        val params: List<ParameterDecl>,
        val results: List<ParameterDecl>,
        val body: BlockStmt?,
        val isMethod: Boolean = receiver != null,
        val isExported: Boolean = name.firstOrNull()?.isUpperCase() == true,
        override val range: TextRange,
        override val kind: String = if (receiver != null) AstNodeKind.METHOD else AstNodeKind.FUNCTION
    ) : GoAstNode

    data class FieldDecl(
        val names: List<String>,
        val nameRanges: List<TextRange>,
        val typeRef: TypeRefNode?,
        val tag: String?,
        val tagRange: TextRange?,
        val isEmbedded: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : GoAstNode

    data class MethodSpec(
        val name: String?,
        val nameRange: TextRange?,
        val params: List<ParameterDecl>,
        val results: List<ParameterDecl>,
        val embeddedType: TypeRefNode?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.METHOD
    ) : GoAstNode

    data class TypeSpec(
        val name: String,
        val nameRange: TextRange,
        val typeParams: List<TypeParam>,
        val isAlias: Boolean,
        val typeRef: TypeRefNode,
        val isExported: Boolean = name.firstOrNull()?.isUpperCase() == true,
        override val range: TextRange,
        override val kind: String = when {
            isAlias -> AstNodeKind.TYPE_ALIAS
            typeRef is StructTypeNode -> AstNodeKind.STRUCT
            typeRef is InterfaceTypeNode -> AstNodeKind.INTERFACE
            else -> AstNodeKind.TYPE_ALIAS
        }
    ) : GoAstNode

    data class TypeDecl(
        val specs: List<TypeSpec>,
        val isGrouped: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.TYPE_ALIAS
    ) : GoAstNode

    data class ValueSpec(
        val names: List<String>,
        val nameRanges: List<TextRange>,
        val typeRef: TypeRefNode?,
        val values: List<ExprNode>,
        val isConst: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.VARIABLE
    ) : GoAstNode

    data class VarOrConstDecl(
        val isConst: Boolean,
        val isGrouped: Boolean,
        val specs: List<ValueSpec>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.VARIABLE
    ) : GoAstNode

    sealed interface TypeRefNode : GoAstNode {
        override val kind: String get() = AstNodeKind.TYPE_REF
    }

    data class NamedTypeNode(
        val qualifier: String?,
        val name: String,
        val typeArgs: List<TypeRefNode>,
        override val range: TextRange
    ) : TypeRefNode

    data class PointerTypeNode(
        val element: TypeRefNode,
        override val range: TextRange
    ) : TypeRefNode

    data class SliceTypeNode(
        val element: TypeRefNode,
        override val range: TextRange
    ) : TypeRefNode

    data class ArrayTypeNode(
        val lengthExpr: ExprNode?,
        val element: TypeRefNode,
        override val range: TextRange
    ) : TypeRefNode

    data class MapTypeNode(
        val keyType: TypeRefNode,
        val valueType: TypeRefNode,
        override val range: TextRange
    ) : TypeRefNode

    data class ChanTypeNode(
        val direction: String, // "both", "send", "recv"
        val element: TypeRefNode,
        override val range: TextRange
    ) : TypeRefNode

    data class FuncTypeNode(
        val params: List<ParameterDecl>,
        val results: List<ParameterDecl>,
        override val range: TextRange
    ) : TypeRefNode

    data class StructTypeNode(
        val fields: List<FieldDecl>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STRUCT
    ) : TypeRefNode

    data class InterfaceTypeNode(
        val members: List<MethodSpec>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.INTERFACE
    ) : TypeRefNode

    data class UnionTypeNode(
        val terms: List<TypeRefNode>,
        val isTilde: Boolean = false,
        override val range: TextRange
    ) : TypeRefNode

    sealed interface StmtNode : GoAstNode {
        override val kind: String get() = AstNodeKind.STATEMENT
    }

    data class BlockStmt(
        val statements: List<StmtNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : StmtNode

    data class DeclStmt(
        val decl: GoAstNode,
        override val range: TextRange
    ) : StmtNode

    data class IfStmt(
        val init: StmtNode?,
        val condition: ExprNode?,
        val thenBranch: BlockStmt,
        val elseBranch: StmtNode?,
        override val range: TextRange
    ) : StmtNode

    data class ForStmt(
        val headerKind: String, // "infinite", "cond", "clause", "range"
        val init: StmtNode?,
        val condition: ExprNode?,
        val post: StmtNode?,
        val rangeExpr: ExprNode?,
        val body: BlockStmt,
        override val range: TextRange
    ) : StmtNode

    data class CaseClause(
        val isDefault: Boolean,
        val expressions: List<ExprNode>,
        val commStmt: StmtNode?,
        val body: List<StmtNode>,
        override val range: TextRange
    ) : StmtNode

    data class SwitchStmt(
        val isTypeSwitch: Boolean,
        val init: StmtNode?,
        val tag: ExprNode?,
        val cases: List<CaseClause>,
        override val range: TextRange
    ) : StmtNode

    data class SelectStmt(
        val cases: List<CaseClause>,
        override val range: TextRange
    ) : StmtNode

    data class GoStmt(
        val call: ExprNode,
        override val range: TextRange
    ) : StmtNode

    data class DeferStmt(
        val call: ExprNode,
        override val range: TextRange
    ) : StmtNode

    data class ReturnStmt(
        val results: List<ExprNode>,
        override val range: TextRange
    ) : StmtNode

    data class BranchStmt(
        val keyword: String,
        val label: String?,
        override val range: TextRange
    ) : StmtNode

    data class LabelStmt(
        val label: String,
        val statement: StmtNode?,
        override val range: TextRange
    ) : StmtNode

    data class AssignStmt(
        val operator: String, // "=", ":=", "+=", etc.
        val lhs: List<ExprNode>,
        val rhs: List<ExprNode>,
        override val range: TextRange
    ) : StmtNode

    data class SendStmt(
        val channel: ExprNode,
        val value: ExprNode,
        override val range: TextRange
    ) : StmtNode

    data class IncDecStmt(
        val target: ExprNode,
        val operator: String, // "++" or "--"
        override val range: TextRange
    ) : StmtNode

    data class ExprStmt(
        val expr: ExprNode,
        override val range: TextRange
    ) : StmtNode

    sealed interface ExprNode : GoAstNode {
        override val kind: String get() = AstNodeKind.EXPRESSION
    }

    data class IdentExpr(
        val name: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IDENTIFIER
    ) : ExprNode

    data class LiteralExpr(
        val raw: String,
        val tokenKind: Int,
        override val range: TextRange,
        override val kind: String = AstNodeKind.LITERAL
    ) : ExprNode

    data class UnaryExpr(
        val operator: String,
        val operand: ExprNode,
        override val range: TextRange
    ) : ExprNode

    data class BinaryExpr(
        val operator: String,
        val left: ExprNode,
        val right: ExprNode,
        override val range: TextRange
    ) : ExprNode

    data class CallExpr(
        val callee: ExprNode,
        val args: List<ExprNode>,
        val hasEllipsis: Boolean,
        override val range: TextRange
    ) : ExprNode

    data class SelectorExpr(
        val target: ExprNode,
        val field: String,
        override val range: TextRange
    ) : ExprNode

    data class IndexOrSliceExpr(
        val target: ExprNode,
        val low: ExprNode?,
        val high: ExprNode?,
        val max: ExprNode?,
        val isSlice: Boolean,
        override val range: TextRange
    ) : ExprNode

    data class TypeAssertExpr(
        val target: ExprNode,
        val assertedType: TypeRefNode?, // null for .(type)
        override val range: TextRange
    ) : ExprNode

    data class CompositeLitExpr(
        val typeRef: TypeRefNode?,
        val elements: List<ExprNode>,
        override val range: TextRange
    ) : ExprNode

    data class FuncLitExpr(
        val params: List<ParameterDecl>,
        val results: List<ParameterDecl>,
        val body: BlockStmt,
        override val range: TextRange
    ) : ExprNode

    data class KeyValueExpr(
        val key: ExprNode,
        val value: ExprNode,
        override val range: TextRange
    ) : ExprNode

    data class CommentNode(
        val text: String,
        val isDoc: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.COMMENT
    ) : GoAstNode

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : GoAstNode
}
