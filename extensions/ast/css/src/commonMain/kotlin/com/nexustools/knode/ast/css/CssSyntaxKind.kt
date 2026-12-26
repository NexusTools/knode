package com.nexustools.knode.ast.css

/**
 * CST node kinds emitted when [com.nexustools.knode.ast.model.AstParseMode.LOSSLESS_CST_AND_AST] is enabled.
 */
object CssSyntaxKind {
    const val STYLESHEET: Int = 1
    const val BACKEND_DIRECTIVE: Int = 2
    const val AT_RULE: Int = 3
    const val MIXIN_DECL: Int = 4
    const val INCLUDE_DIRECTIVE: Int = 5
    const val USE_OR_FORWARD: Int = 6
    const val RULE_SET: Int = 7
    const val SELECTOR_LIST: Int = 8
    const val DECLARATION: Int = 9
    const val VARIABLE_DECL: Int = 10
    const val COMMENT: Int = 11
    const val TOKEN: Int = 12
    const val ERROR: Int = 13
}
