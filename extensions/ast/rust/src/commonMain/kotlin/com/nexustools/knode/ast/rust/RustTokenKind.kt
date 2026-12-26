package com.nexustools.knode.ast.rust

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Token kind constants for Rust 2024 lexical analysis.
 */
object RustTokenKind {
    const val EOF: Int = 0
    const val IDENTIFIER: Int = 1
    const val KEYWORD: Int = 2
    const val CONTROL_KEYWORD: Int = 3
    const val SOFT_KEYWORD: Int = 4
    const val TYPE_KEYWORD: Int = 5
    const val LIFETIME: Int = 6
    const val NUMBER: Int = 7
    const val STRING: Int = 8
    const val RAW_STRING: Int = 9
    const val BYTE_STRING: Int = 10
    const val C_STRING: Int = 11
    const val CHAR_LITERAL: Int = 12
    const val COMMENT: Int = 13
    const val DOC_COMMENT: Int = 14
    const val OPERATOR: Int = 15
    const val PUNCTUATION: Int = 16
    const val LPAREN: Int = 17
    const val RPAREN: Int = 18
    const val LBRACKET: Int = 19
    const val RBRACKET: Int = 20
    const val LBRACE: Int = 21
    const val RBRACE: Int = 22
    const val LT: Int = 23
    const val GT: Int = 24
    const val RSHIFT: Int = 25
    const val PATH_SEP: Int = 26
    const val ARROW: Int = 27
    const val FAT_ARROW: Int = 28
    const val HASH: Int = 29
    const val BANG: Int = 30
    const val QUESTION: Int = 31
    const val SEMICOLON: Int = 32
    const val COLON: Int = 33
    const val COMMA: Int = 34
    const val DOT: Int = 35
    const val DOTDOT: Int = 36
    const val DOTDOTEQ: Int = 37
    const val STAR: Int = 38
    const val AMP: Int = 39
    const val ASSIGN: Int = 40
    const val PIPE: Int = 41
    const val AT: Int = 42
    const val DOLLAR: Int = 43
    const val WHITESPACE: Int = 44
    const val NEWLINE: Int = 45
    const val INVALID: Int = 46

    const val FLAG_RAW_STRING: Int = 1 shl 0
    const val FLAG_BYTE_LITERAL: Int = 1 shl 1
    const val FLAG_C_STRING: Int = 1 shl 2
    const val FLAG_RAW_IDENT: Int = 1 shl 3

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        EOF -> AstTokenCategory.EOF
        IDENTIFIER -> AstTokenCategory.IDENTIFIER
        KEYWORD, TYPE_KEYWORD -> AstTokenCategory.KEYWORD
        CONTROL_KEYWORD -> AstTokenCategory.CONTROL_KEYWORD
        SOFT_KEYWORD -> AstTokenCategory.SOFT_KEYWORD
        LIFETIME -> AstTokenCategory.ANNOTATION
        NUMBER -> AstTokenCategory.NUMBER
        STRING, RAW_STRING, BYTE_STRING, C_STRING, CHAR_LITERAL -> AstTokenCategory.STRING
        COMMENT -> AstTokenCategory.COMMENT
        DOC_COMMENT -> AstTokenCategory.DOC_COMMENT
        OPERATOR, LT, GT, RSHIFT, BANG, STAR, AMP, ASSIGN, PIPE -> AstTokenCategory.OPERATOR
        PUNCTUATION, LPAREN, RPAREN, LBRACKET, RBRACKET, LBRACE, RBRACE,
        PATH_SEP, ARROW, FAT_ARROW, HASH, QUESTION, SEMICOLON, COLON,
        COMMA, DOT, DOTDOT, DOTDOTEQ, AT, DOLLAR -> AstTokenCategory.PUNCTUATION
        WHITESPACE -> AstTokenCategory.WHITESPACE
        NEWLINE -> AstTokenCategory.NEWLINE
        else -> AstTokenCategory.INVALID
    }
}
