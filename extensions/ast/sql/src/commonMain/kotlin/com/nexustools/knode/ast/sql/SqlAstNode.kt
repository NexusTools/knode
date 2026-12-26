package com.nexustools.knode.ast.sql

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes for ANSI SQL, PostgreSQL, MySQL, and SQLite DDL, DML, CTEs, and window functions.
 */
sealed interface SqlAstNode : AstNode {

    data class ColumnDef(
        val name: String,
        val nameRange: TextRange,
        val dataType: String,
        val isPrimaryKey: Boolean,
        val isNotNull: Boolean,
        val hasDefault: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : SqlAstNode

    data class CreateTableStmt(
        val tableName: String,
        val nameRange: TextRange,
        val ifNotExists: Boolean,
        val isTemporary: Boolean,
        val columns: List<ColumnDef>,
        val constraintCount: Int,
        val asSelect: SelectStmt?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STRUCT
    ) : SqlAstNode

    data class CreateViewStmt(
        val viewName: String,
        val nameRange: TextRange,
        val isMaterialized: Boolean,
        val orReplace: Boolean,
        val query: SqlAstNode?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.INTERFACE
    ) : SqlAstNode

    data class CreateIndexStmt(
        val indexName: String,
        val nameRange: TextRange,
        val isUnique: Boolean,
        val tableName: String,
        val columns: List<String>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PROPERTY
    ) : SqlAstNode

    data class CreateTriggerStmt(
        val triggerName: String,
        val nameRange: TextRange,
        val timing: String, // BEFORE / AFTER / INSTEAD OF
        val event: String,  // INSERT / UPDATE / DELETE
        val tableName: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.METHOD
    ) : SqlAstNode

    data class CreateFunctionStmt(
        val functionName: String,
        val nameRange: TextRange,
        val orReplace: Boolean,
        val params: List<String>,
        val returnType: String?,
        val language: String?,
        val body: String?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FUNCTION
    ) : SqlAstNode

    data class AlterStmt(
        val objectKind: String,
        val objectName: String,
        val nameRange: TextRange,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : SqlAstNode

    data class DropStmt(
        val objectKind: String,
        val objectName: String,
        val nameRange: TextRange,
        val ifExists: Boolean,
        val isCascade: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : SqlAstNode

    data class CreateExtensionStmt(
        val extensionName: String,
        val nameRange: TextRange,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : SqlAstNode

    data class CteDef(
        val name: String,
        val nameRange: TextRange,
        val columns: List<String>,
        val query: SqlAstNode,
        override val range: TextRange,
        override val kind: String = AstNodeKind.MODULE
    ) : SqlAstNode

    data class WindowSpec(
        val windowName: String?,
        val partitionBy: List<ExprNode>,
        val orderBy: List<ExprNode>,
        val frameClause: String?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPRESSION
    ) : SqlAstNode

    data class SelectStmt(
        val ctes: List<CteDef>,
        val isRecursive: Boolean,
        val isDistinct: Boolean,
        val projections: List<ExprNode>,
        val fromTables: List<String>,
        val joinCount: Int,
        val whereExpr: ExprNode?,
        val groupBy: List<ExprNode>,
        val havingExpr: ExprNode?,
        val windows: List<WindowSpec>,
        val orderBy: List<ExprNode>,
        val limitExpr: ExprNode?,
        val offsetExpr: ExprNode?,
        val setOperation: String?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : SqlAstNode

    data class InsertStmt(
        val tableName: String,
        val nameRange: TextRange,
        val columns: List<String>,
        val rowCount: Int,
        val hasOnConflict: Boolean,
        val hasReturning: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : SqlAstNode

    data class UpdateStmt(
        val tableName: String,
        val nameRange: TextRange,
        val assignmentCount: Int,
        val whereExpr: ExprNode?,
        val hasReturning: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : SqlAstNode

    data class DeleteStmt(
        val tableName: String,
        val nameRange: TextRange,
        val whereExpr: ExprNode?,
        val hasReturning: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : SqlAstNode

    data class MergeStmt(
        val targetTable: String,
        val nameRange: TextRange,
        val sourceTable: String,
        val whenCount: Int,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : SqlAstNode

    data class GenericSqlStmt(
        val keyword: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : SqlAstNode

    sealed interface ExprNode : SqlAstNode {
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

    data class BinaryExpr(
        val operator: String,
        val left: ExprNode,
        val right: ExprNode,
        override val range: TextRange
    ) : ExprNode

    data class UnaryExpr(
        val operator: String,
        val operand: ExprNode,
        override val range: TextRange
    ) : ExprNode

    data class CallExpr(
        val functionName: String,
        val args: List<ExprNode>,
        val overWindow: WindowSpec?,
        override val range: TextRange
    ) : ExprNode

    data class CaseExpr(
        val subject: ExprNode?,
        val whenCount: Int,
        override val range: TextRange
    ) : ExprNode

    data class CommentNode(
        val text: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.COMMENT
    ) : SqlAstNode

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : SqlAstNode
}
