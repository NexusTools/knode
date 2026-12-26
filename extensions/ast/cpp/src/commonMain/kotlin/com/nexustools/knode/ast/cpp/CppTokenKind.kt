package com.nexustools.knode.ast.cpp

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Token kind constants for C++23 and C++ preprocessor lexical analysis.
 */
object CppTokenKind {
    const val EOF: Int = 0
    const val IDENTIFIER: Int = 1
    const val KEYWORD: Int = 2
    const val CONTROL_KEYWORD: Int = 3
    const val SOFT_KEYWORD: Int = 4
    const val TYPE_KEYWORD: Int = 5
    const val NUMBER: Int = 6
    const val STRING: Int = 7
    const val RAW_STRING: Int = 8
    const val CHAR_LITERAL: Int = 9
    const val COMMENT: Int = 10
    const val DOC_COMMENT: Int = 11
    const val PREPROCESSOR_DIRECTIVE: Int = 12
    const val PREPROCESSOR_HEADER: Int = 13
    const val OPERATOR: Int = 14
    const val PUNCTUATION: Int = 15
    const val LPAREN: Int = 16
    const val RPAREN: Int = 17
    const val LBRACKET: Int = 18
    const val RBRACKET: Int = 19
    const val LBRACE: Int = 20
    const val RBRACE: Int = 21
    const val DOUBLE_LBRACKET: Int = 22
    const val DOUBLE_RBRACKET: Int = 23
    const val LT: Int = 24
    const val GT: Int = 25
    const val RSHIFT: Int = 26
    const val SCOPE: Int = 27
    const val SEMICOLON: Int = 28
    const val COMMA: Int = 29
    const val DOT: Int = 30
    const val ARROW: Int = 31
    const val ELLIPSIS: Int = 32
    const val COLON: Int = 33
    const val QUESTION: Int = 34
    const val STAR: Int = 35
    const val AMP: Int = 36
    const val ASSIGN: Int = 37
    const val TILDE: Int = 38
    const val SPACESHIP: Int = 39
    const val WHITESPACE: Int = 40
    const val NEWLINE: Int = 41
    const val INVALID: Int = 42

    const val FLAG_DIGRAPH: Int = 1 shl 0
    const val FLAG_PREPROCESSOR_LINE: Int = 1 shl 1
    const val FLAG_MULTILINE_MACRO: Int = 1 shl 2
    const val FLAG_RAW_STRING: Int = 1 shl 3

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        EOF -> AstTokenCategory.EOF
        IDENTIFIER -> AstTokenCategory.IDENTIFIER
        KEYWORD, TYPE_KEYWORD -> AstTokenCategory.KEYWORD
        CONTROL_KEYWORD -> AstTokenCategory.CONTROL_KEYWORD
        SOFT_KEYWORD -> AstTokenCategory.SOFT_KEYWORD
        NUMBER -> AstTokenCategory.NUMBER
        STRING, RAW_STRING, CHAR_LITERAL, PREPROCESSOR_HEADER -> AstTokenCategory.STRING
        COMMENT -> AstTokenCategory.COMMENT
        DOC_COMMENT -> AstTokenCategory.DOC_COMMENT
        PREPROCESSOR_DIRECTIVE -> AstTokenCategory.PREPROCESSOR
        OPERATOR, LT, GT, RSHIFT, STAR, AMP, ASSIGN, TILDE, SPACESHIP -> AstTokenCategory.OPERATOR
        PUNCTUATION, LPAREN, RPAREN, LBRACKET, RBRACKET, LBRACE, RBRACE,
        DOUBLE_LBRACKET, DOUBLE_RBRACKET, SCOPE, SEMICOLON, COMMA, DOT,
        ARROW, ELLIPSIS, COLON, QUESTION -> AstTokenCategory.PUNCTUATION
        WHITESPACE -> AstTokenCategory.WHITESPACE
        NEWLINE -> AstTokenCategory.NEWLINE
        else -> AstTokenCategory.INVALID
    }
}
