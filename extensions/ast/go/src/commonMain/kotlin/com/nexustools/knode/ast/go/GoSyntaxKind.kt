package com.nexustools.knode.ast.go

/**
 * Concrete Syntax Tree (CST) node kind constants emitted into [com.nexustools.knode.ast.syntax.SyntaxTree]
 * when [com.nexustools.knode.ast.model.AstParseMode.LOSSLESS_CST_AND_AST] is enabled.
 */
object GoSyntaxKind {
    const val SOURCE_FILE: Int = 1
    const val PACKAGE_CLAUSE: Int = 2
    const val IMPORT_DECL: Int = 3
    const val IMPORT_SPEC: Int = 4
    const val FUNC_DECL: Int = 5
    const val RECEIVER: Int = 6
    const val TYPE_PARAM_LIST: Int = 7
    const val TYPE_PARAM: Int = 8
    const val PARAM_LIST: Int = 9
    const val PARAM_DECL: Int = 10
    const val TYPE_DECL: Int = 11
    const val TYPE_SPEC: Int = 12
    const val STRUCT_TYPE: Int = 13
    const val FIELD_DECL: Int = 14
    const val INTERFACE_TYPE: Int = 15
    const val METHOD_SPEC: Int = 16
    const val VAR_DECL: Int = 17
    const val CONST_DECL: Int = 18
    const val VALUE_SPEC: Int = 19
    const val BLOCK: Int = 20
    const val STATEMENT: Int = 21
    const val TYPE_EXPR: Int = 22
    const val EXPR: Int = 23
    const val COMMENT: Int = 24
    const val TOKEN: Int = 25
    const val ERROR: Int = 26
}
