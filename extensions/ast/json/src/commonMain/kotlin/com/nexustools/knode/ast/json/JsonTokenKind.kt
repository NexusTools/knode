package com.nexustools.knode.ast.json

import com.nexustools.knode.ast.model.AstTokenCategory

internal object JsonTokenKind {
    const val LBRACE: Int = 1
    const val RBRACE: Int = 2
    const val LBRACKET: Int = 3
    const val RBRACKET: Int = 4
    const val COLON: Int = 5
    const val COMMA: Int = 6
    const val STRING: Int = 7
    const val SINGLE_STRING: Int = 8
    const val IDENTIFIER: Int = 9
    const val NUMBER: Int = 10
    const val TRUE: Int = 11
    const val FALSE: Int = 12
    const val NULL: Int = 13
    const val INFINITY: Int = 14
    const val NAN: Int = 15
    const val LINE_COMMENT: Int = 16
    const val BLOCK_COMMENT: Int = 17
    const val INVALID: Int = 18
    const val EOF: Int = 19

    const val FLAG_UNTERMINATED: Int = 1 shl 0
    const val FLAG_HEX_NUMBER: Int = 1 shl 1
    const val FLAG_LEADING_PLUS: Int = 1 shl 2
    const val FLAG_LEADING_OR_TRAILING_DOT: Int = 1 shl 3
    const val FLAG_LEADING_ZERO: Int = 1 shl 4
    const val FLAG_SIGNED_SPECIAL_NUMBER: Int = 1 shl 5
    const val FLAG_ESCAPED: Int = 1 shl 6

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        LBRACE, RBRACE, LBRACKET, RBRACKET, COLON, COMMA -> AstTokenCategory.PUNCTUATION
        STRING, SINGLE_STRING -> AstTokenCategory.STRING
        IDENTIFIER -> AstTokenCategory.PROPERTY_IDENTIFIER
        NUMBER, INFINITY, NAN -> AstTokenCategory.NUMBER
        TRUE, FALSE, NULL -> AstTokenCategory.KEYWORD
        LINE_COMMENT, BLOCK_COMMENT -> AstTokenCategory.COMMENT
        EOF -> AstTokenCategory.EOF
        else -> AstTokenCategory.INVALID
    }
}
