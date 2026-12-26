package com.nexustools.knode.ast.sql

/**
 * CST node kinds emitted when [com.nexustools.knode.ast.model.AstParseMode.LOSSLESS_CST_AND_AST] is enabled.
 */
object SqlSyntaxKind {
    const val SCRIPT: Int = 1
    const val CREATE_TABLE: Int = 2
    const val CREATE_VIEW: Int = 3
    const val CREATE_INDEX: Int = 4
    const val CREATE_TRIGGER: Int = 5
    const val CREATE_FUNCTION: Int = 6
    const val ALTER_STMT: Int = 7
    const val DROP_STMT: Int = 8
    const val WITH_CLAUSE: Int = 9
    const val CTE_DEF: Int = 10
    const val SELECT_STMT: Int = 11
    const val INSERT_STMT: Int = 12
    const val UPDATE_STMT: Int = 13
    const val DELETE_STMT: Int = 14
    const val MERGE_STMT: Int = 15
    const val WINDOW_CLAUSE: Int = 16
    const val COLUMN_DEF: Int = 17
    const val EXPR: Int = 18
    const val COMMENT: Int = 19
    const val TOKEN: Int = 20
    const val ERROR: Int = 21
}
