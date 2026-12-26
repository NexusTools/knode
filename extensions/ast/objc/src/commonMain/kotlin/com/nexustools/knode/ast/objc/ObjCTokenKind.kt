package com.nexustools.knode.ast.objc

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Token kind constants for Objective-C and Objective-C++ lexical analysis.
 */
object ObjCTokenKind {
    const val EOF: Int = 0
    const val IDENTIFIER: Int = 1
    const val KEYWORD: Int = 2
    const val CONTROL_KEYWORD: Int = 3
    const val AT_KEYWORD: Int = 4
    const val TYPE_KEYWORD: Int = 5
    const val NUMBER: Int = 6
    const val STRING: Int = 7
    const val OBJC_STRING: Int = 8
    const val RAW_STRING: Int = 9
    const val CHAR_LITERAL: Int = 10
    const val COMMENT: Int = 11
    const val DOC_COMMENT: Int = 12
    const val PREPROCESSOR_DIRECTIVE: Int = 13
    const val PREPROCESSOR_HEADER: Int = 14
    const val OPERATOR: Int = 15
    const val PUNCTUATION: Int = 16
    const val LPAREN: Int = 17
    const val RPAREN: Int = 18
    const val LBRACKET: Int = 19
    const val RBRACKET: Int = 20
    const val LBRACE: Int = 21
    const val RBRACE: Int = 22
    const val AT: Int = 23
    const val CARET: Int = 24
    const val PLUS: Int = 25
    const val MINUS: Int = 26
    const val STAR: Int = 27
    const val COLON: Int = 28
    const val SEMICOLON: Int = 29
    const val COMMA: Int = 30
    const val DOT: Int = 31
    const val ARROW: Int = 32
    const val SCOPE: Int = 33
    const val LT: Int = 34
    const val GT: Int = 35
    const val RSHIFT: Int = 36
    const val ASSIGN: Int = 37
    const val ELLIPSIS: Int = 38
    const val WHITESPACE: Int = 39
    const val NEWLINE: Int = 40
    const val INVALID: Int = 41

    const val FLAG_PREPROCESSOR_LINE: Int = 1 shl 0
    const val FLAG_MULTILINE_MACRO: Int = 1 shl 1
    const val FLAG_RAW_STRING: Int = 1 shl 2

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        EOF -> AstTokenCategory.EOF
        IDENTIFIER -> AstTokenCategory.IDENTIFIER
        KEYWORD, TYPE_KEYWORD, AT_KEYWORD -> AstTokenCategory.KEYWORD
        CONTROL_KEYWORD -> AstTokenCategory.CONTROL_KEYWORD
        NUMBER -> AstTokenCategory.NUMBER
        STRING, OBJC_STRING, RAW_STRING, CHAR_LITERAL, PREPROCESSOR_HEADER -> AstTokenCategory.STRING
        COMMENT -> AstTokenCategory.COMMENT
        DOC_COMMENT -> AstTokenCategory.DOC_COMMENT
        PREPROCESSOR_DIRECTIVE -> AstTokenCategory.PREPROCESSOR
        OPERATOR, CARET, PLUS, MINUS, STAR, LT, GT, RSHIFT, ASSIGN -> AstTokenCategory.OPERATOR
        PUNCTUATION, LPAREN, RPAREN, LBRACKET, RBRACKET, LBRACE, RBRACE,
        AT, COLON, SEMICOLON, COMMA, DOT, ARROW, SCOPE, ELLIPSIS -> AstTokenCategory.PUNCTUATION
        WHITESPACE -> AstTokenCategory.WHITESPACE
        NEWLINE -> AstTokenCategory.NEWLINE
        else -> AstTokenCategory.INVALID
    }
}
