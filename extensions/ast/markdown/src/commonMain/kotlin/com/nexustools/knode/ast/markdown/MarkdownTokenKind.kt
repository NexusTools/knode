package com.nexustools.knode.ast.markdown

import com.nexustools.knode.ast.model.AstTokenCategory

internal object MarkdownTokenKind {
    const val FRONTMATTER_DELIM: Int = 1
    const val FRONTMATTER_LINE: Int = 2
    const val ATX_HEADING: Int = 3
    const val SETEXT_UNDERLINE: Int = 4
    const val CODE_FENCE_OPEN: Int = 5
    const val CODE_FENCE_LINE: Int = 6
    const val CODE_FENCE_CLOSE: Int = 7
    const val THEMATIC_BREAK: Int = 8
    const val BLOCKQUOTE: Int = 9
    const val LIST_MARKER: Int = 10
    const val TASK_CHECKBOX: Int = 11
    const val TABLE_PIPE: Int = 12
    const val INLINE_CODE: Int = 13
    const val IMAGE_BANG: Int = 14
    const val LBRACKET: Int = 15
    const val RBRACKET: Int = 16
    const val LPAREN: Int = 17
    const val RPAREN: Int = 18
    const val AUTOLINK: Int = 19
    const val EMPHASIS_DELIM: Int = 20
    const val STRONG_DELIM: Int = 21
    const val STRIKE_DELIM: Int = 22
    const val TEXT: Int = 23
    const val NEWLINE: Int = 24
    const val EOF: Int = 25

    const val FLAG_UNTERMINATED: Int = 1 shl 0
    const val FLAG_TASK_CHECKED: Int = 1 shl 1
    const val FLAG_ORDERED_LIST: Int = 1 shl 2
    const val FLAG_SETEXT_H1: Int = 1 shl 3
    const val FLAG_TILDE_FENCE: Int = 1 shl 4
    const val FLAG_BARE_AUTOLINK: Int = 1 shl 5

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        FRONTMATTER_DELIM -> AstTokenCategory.PREPROCESSOR
        FRONTMATTER_LINE -> AstTokenCategory.PROPERTY_IDENTIFIER
        ATX_HEADING, SETEXT_UNDERLINE -> AstTokenCategory.KEYWORD
        CODE_FENCE_OPEN, CODE_FENCE_CLOSE -> AstTokenCategory.STRING_TEMPLATE_DELIMITER
        CODE_FENCE_LINE, INLINE_CODE -> AstTokenCategory.STRING
        THEMATIC_BREAK, BLOCKQUOTE, LIST_MARKER, TABLE_PIPE,
        IMAGE_BANG, LBRACKET, RBRACKET, LPAREN, RPAREN -> AstTokenCategory.PUNCTUATION
        TASK_CHECKBOX -> AstTokenCategory.ANNOTATION
        AUTOLINK -> AstTokenCategory.SELECTOR
        EMPHASIS_DELIM, STRONG_DELIM, STRIKE_DELIM -> AstTokenCategory.OPERATOR
        TEXT -> AstTokenCategory.IDENTIFIER
        NEWLINE -> AstTokenCategory.NEWLINE
        EOF -> AstTokenCategory.EOF
        else -> AstTokenCategory.INVALID
    }
}
