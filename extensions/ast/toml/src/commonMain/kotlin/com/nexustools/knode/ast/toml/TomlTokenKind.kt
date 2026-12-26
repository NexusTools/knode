package com.nexustools.knode.ast.toml

import com.nexustools.knode.ast.model.AstTokenCategory

internal object TomlTokenKind {
    const val LBRACKET: Int = 1
    const val RBRACKET: Int = 2
    const val DOUBLE_LBRACKET: Int = 3
    const val DOUBLE_RBRACKET: Int = 4
    const val LBRACE: Int = 5
    const val RBRACE: Int = 6
    const val EQUALS: Int = 7
    const val DOT: Int = 8
    const val COMMA: Int = 9
    const val BARE_KEY: Int = 10
    const val BASIC_STRING: Int = 11
    const val MULTILINE_BASIC_STRING: Int = 12
    const val LITERAL_STRING: Int = 13
    const val MULTILINE_LITERAL_STRING: Int = 14
    const val INTEGER: Int = 15
    const val FLOAT: Int = 16
    const val BOOLEAN: Int = 17
    const val DATETIME: Int = 18
    const val COMMENT: Int = 19
    const val NEWLINE: Int = 20
    const val INVALID: Int = 21
    const val EOF: Int = 22

    const val FLAG_UNTERMINATED: Int = 1 shl 0
    const val FLAG_HEX: Int = 1 shl 1
    const val FLAG_OCT: Int = 1 shl 2
    const val FLAG_BIN: Int = 1 shl 3
    const val FLAG_SPECIAL_FLOAT: Int = 1 shl 4
    const val FLAG_OFFSET_DATETIME: Int = 1 shl 5
    const val FLAG_LOCAL_DATETIME: Int = 1 shl 6
    const val FLAG_LOCAL_DATE: Int = 1 shl 7
    const val FLAG_LOCAL_TIME: Int = 1 shl 8
    const val FLAG_ESCAPED: Int = 1 shl 9

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        LBRACKET, RBRACKET, DOUBLE_LBRACKET, DOUBLE_RBRACKET,
        LBRACE, RBRACE, EQUALS, DOT, COMMA -> AstTokenCategory.PUNCTUATION
        BARE_KEY -> AstTokenCategory.PROPERTY_IDENTIFIER
        BASIC_STRING, MULTILINE_BASIC_STRING, LITERAL_STRING, MULTILINE_LITERAL_STRING -> AstTokenCategory.STRING
        INTEGER, FLOAT, DATETIME -> AstTokenCategory.NUMBER
        BOOLEAN -> AstTokenCategory.KEYWORD
        COMMENT -> AstTokenCategory.COMMENT
        NEWLINE -> AstTokenCategory.NEWLINE
        EOF -> AstTokenCategory.EOF
        else -> AstTokenCategory.INVALID
    }
}
