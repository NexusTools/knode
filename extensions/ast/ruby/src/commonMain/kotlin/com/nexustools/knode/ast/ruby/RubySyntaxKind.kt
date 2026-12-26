package com.nexustools.knode.ast.ruby

/**
 * CST node kinds emitted when [com.nexustools.knode.ast.model.AstParseMode.LOSSLESS_CST_AND_AST] is enabled.
 */
object RubySyntaxKind {
    const val PROGRAM: Int = 1
    const val MODULE_DECL: Int = 2
    const val CLASS_DECL: Int = 3
    const val SINGLETON_CLASS_DECL: Int = 4
    const val DEF_DECL: Int = 5
    const val PARAM_LIST: Int = 6
    const val PARAM_DECL: Int = 7
    const val BLOCK: Int = 8
    const val STATEMENT: Int = 9
    const val EXPR: Int = 10
    const val REQUIRE_CALL: Int = 11
    const val ATTR_DECL: Int = 12
    const val HEREDOC: Int = 13
    const val COMMENT: Int = 14
    const val TOKEN: Int = 15
    const val ERROR: Int = 16
}
