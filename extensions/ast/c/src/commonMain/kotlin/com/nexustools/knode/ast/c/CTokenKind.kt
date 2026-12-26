package com.nexustools.knode.ast.c

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Token kind constants for C23 and C preprocessor lexical analysis.
 */
object CTokenKind {
    const val EOF: Int = 0
    const val IDENTIFIER: Int = 1
    const val KEYWORD: Int = 2
    const val CONTROL_KEYWORD: Int = 3
    const val TYPE_KEYWORD: Int = 4
    const val NUMBER: Int = 5
    const val STRING: Int = 6
    const val CHAR_LITERAL: Int = 7
    const val COMMENT: Int = 8
    const val DOC_COMMENT: Int = 9
    const val PREPROCESSOR_DIRECTIVE: Int = 10
    const val PREPROCESSOR_HEADER: Int = 11
    const val OPERATOR: Int = 12
    const val PUNCTUATION: Int = 13
    const val LPAREN: Int = 14
    const val RPAREN: Int = 15
    const val LBRACKET: Int = 16
    const val RBRACKET: Int = 17
    const val LBRACE: Int = 18
    const val RBRACE: Int = 19
    const val SEMICOLON: Int = 20
    const val COMMA: Int = 21
    const val DOT: Int = 22
    const val ARROW: Int = 23
    const val ELLIPSIS: Int = 24
    const val COLON: Int = 25
    const val QUESTION: Int = 26
    const val STAR: Int = 27
    const val ASSIGN: Int = 28
    const val DOUBLE_LBRACKET: Int = 29
    const val DOUBLE_RBRACKET: Int = 30
    const val WHITESPACE: Int = 31
    const val NEWLINE: Int = 32
    const val INVALID: Int = 33

    const val FLAG_DIGRAPH: Int = 1 shl 0
    const val FLAG_PREPROCESSOR_LINE: Int = 1 shl 1
    const val FLAG_MULTILINE_MACRO: Int = 1 shl 2

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        EOF -> AstTokenCategory.EOF
        IDENTIFIER -> AstTokenCategory.IDENTIFIER
        KEYWORD -> AstTokenCategory.KEYWORD
        CONTROL_KEYWORD -> AstTokenCategory.CONTROL_KEYWORD
        TYPE_KEYWORD -> AstTokenCategory.KEYWORD
        NUMBER -> AstTokenCategory.NUMBER
        STRING, CHAR_LITERAL, PREPROCESSOR_HEADER -> AstTokenCategory.STRING
        COMMENT -> AstTokenCategory.COMMENT
        DOC_COMMENT -> AstTokenCategory.DOC_COMMENT
        PREPROCESSOR_DIRECTIVE -> AstTokenCategory.PREPROCESSOR
        OPERATOR, STAR, ASSIGN -> AstTokenCategory.OPERATOR
        PUNCTUATION, LPAREN, RPAREN, LBRACKET, RBRACKET, LBRACE, RBRACE,
        SEMICOLON, COMMA, DOT, ARROW, ELLIPSIS, COLON, QUESTION,
        DOUBLE_LBRACKET, DOUBLE_RBRACKET -> AstTokenCategory.PUNCTUATION
        WHITESPACE -> AstTokenCategory.WHITESPACE
        NEWLINE -> AstTokenCategory.NEWLINE
        else -> AstTokenCategory.INVALID
    }
}
