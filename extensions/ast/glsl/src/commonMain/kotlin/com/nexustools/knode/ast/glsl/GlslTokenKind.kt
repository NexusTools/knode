package com.nexustools.knode.ast.glsl

import com.nexustools.knode.ast.model.AstTokenCategory

internal object GlslTokenKind {
    const val PREPROCESSOR: Int = 1
    const val ATTRIBUTE: Int = 2
    const val KEYWORD: Int = 3
    const val CONTROL_KEYWORD: Int = 4
    const val QUALIFIER: Int = 5
    const val TYPE: Int = 6
    const val IDENTIFIER: Int = 7
    const val NUMBER: Int = 8
    const val STRING: Int = 9
    const val OPERATOR: Int = 10
    const val LBRACE: Int = 11
    const val RBRACE: Int = 12
    const val LPAREN: Int = 13
    const val RPAREN: Int = 14
    const val LBRACKET: Int = 15
    const val RBRACKET: Int = 16
    const val LANGLE: Int = 17
    const val RANGLE: Int = 18
    const val COLON: Int = 19
    const val SEMI: Int = 20
    const val COMMA: Int = 21
    const val DOT: Int = 22
    const val ARROW: Int = 23
    const val LINE_COMMENT: Int = 24
    const val BLOCK_COMMENT: Int = 25
    const val INVALID: Int = 26
    const val EOF: Int = 27

    const val FLAG_UNTERMINATED: Int = 1 shl 0

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        PREPROCESSOR -> AstTokenCategory.PREPROCESSOR
        ATTRIBUTE -> AstTokenCategory.ANNOTATION
        KEYWORD, QUALIFIER -> AstTokenCategory.KEYWORD
        CONTROL_KEYWORD -> AstTokenCategory.CONTROL_KEYWORD
        TYPE -> AstTokenCategory.TYPE_IDENTIFIER
        IDENTIFIER -> AstTokenCategory.IDENTIFIER
        NUMBER -> AstTokenCategory.NUMBER
        STRING -> AstTokenCategory.STRING
        OPERATOR, ARROW, LANGLE, RANGLE -> AstTokenCategory.OPERATOR
        LBRACE, RBRACE, LPAREN, RPAREN, LBRACKET, RBRACKET, COLON, SEMI, COMMA, DOT -> AstTokenCategory.PUNCTUATION
        LINE_COMMENT, BLOCK_COMMENT -> AstTokenCategory.COMMENT
        EOF -> AstTokenCategory.EOF
        else -> AstTokenCategory.INVALID
    }
}
