package com.nexustools.knode.ast.c

/**
 * CST node kinds emitted into [com.nexustools.knode.ast.syntax.SyntaxTree] for C23.
 */
object CSyntaxKind {
    const val TRANSLATION_UNIT: Int = 1
    const val PREPROCESSOR: Int = 2
    const val ATTRIBUTE: Int = 3
    const val STRUCT_OR_UNION: Int = 4
    const val ENUM_DECL: Int = 5
    const val TYPEDEF_DECL: Int = 6
    const val FUNCTION_DECL: Int = 7
    const val VARIABLE_DECL: Int = 8
    const val PARAMETER_LIST: Int = 9
    const val PARAMETER: Int = 10
    const val BLOCK: Int = 11
    const val STATEMENT: Int = 12
    const val LEAF_TOKEN: Int = 13
    const val ERROR_NODE: Int = 14
}
