package com.nexustools.knode.ast.html

/**
 * CST node kinds emitted when [com.nexustools.knode.ast.model.AstParseMode.LOSSLESS_CST_AND_AST] is enabled.
 */
object HtmlSyntaxKind {
    const val DOCUMENT: Int = 1
    const val DOCTYPE: Int = 2
    const val PROCESSING_INSTRUCTION: Int = 3
    const val ELEMENT: Int = 4
    const val ATTRIBUTE: Int = 5
    const val TEXT: Int = 6
    const val CDATA: Int = 7
    const val COMMENT: Int = 8
    const val TOKEN: Int = 9
    const val ERROR: Int = 10
}
