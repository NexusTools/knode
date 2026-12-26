package com.nexustools.knode.ast.python

/**
 * Concrete Syntax Tree (CST) node kinds emitted into [com.nexustools.knode.ast.syntax.SyntaxTree]
 * when parsing Python in lossless mode.
 */
object PythonSyntaxKind {
    const val PROGRAM: Int = 1
    const val IMPORT_STMT: Int = 2
    const val DECORATOR: Int = 3
    const val FUNCTION_DEF: Int = 4
    const val CLASS_DEF: Int = 5
    const val TYPE_ALIAS: Int = 6
    const val TYPE_PARAMS: Int = 7
    const val PARAMETER_LIST: Int = 8
    const val PARAMETER: Int = 9
    const val BLOCK: Int = 10
    const val MATCH_STMT: Int = 11
    const val CASE_CLAUSE: Int = 12
    const val CONTROL_STMT: Int = 13
    const val SIMPLE_STMT: Int = 14
    const val EXPRESSION: Int = 15
    const val LEAF_TOKEN: Int = 16
    const val ERROR_NODE: Int = 17
}
