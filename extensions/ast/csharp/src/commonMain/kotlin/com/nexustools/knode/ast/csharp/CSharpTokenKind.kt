package com.nexustools.knode.ast.csharp

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Token kind constants for C# 13 lexical analysis.
 */
object CSharpTokenKind {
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
    const val INTERP_START: Int = 10
    const val INTERP_END: Int = 11
    const val INTERP_EXPR_START: Int = 12
    const val INTERP_EXPR_END: Int = 13
    const val INTERP_FORMAT_SPEC: Int = 14
    const val STRING_ESCAPE: Int = 15
    const val COMMENT: Int = 16
    const val DOC_COMMENT: Int = 17
    const val PREPROCESSOR_DIRECTIVE: Int = 18
    const val OPERATOR: Int = 19
    const val PUNCTUATION: Int = 20
    const val LPAREN: Int = 21
    const val RPAREN: Int = 22
    const val LBRACKET: Int = 23
    const val RBRACKET: Int = 24
    const val LBRACE: Int = 25
    const val RBRACE: Int = 26
    const val LT: Int = 27
    const val GT: Int = 28
    const val RSHIFT: Int = 29
    const val LAMBDA_ARROW: Int = 30
    const val SEMICOLON: Int = 31
    const val COMMA: Int = 32
    const val DOT: Int = 33
    const val COLON: Int = 34
    const val QUESTION: Int = 35
    const val ASSIGN: Int = 36
    const val TILDE: Int = 37
    const val WHITESPACE: Int = 38
    const val NEWLINE: Int = 39
    const val INVALID: Int = 40

    const val FLAG_VERBATIM_STRING: Int = 1 shl 0
    const val FLAG_RAW_STRING: Int = 1 shl 1
    const val FLAG_INTERPOLATED: Int = 1 shl 2
    const val FLAG_PREPROCESSOR_LINE: Int = 1 shl 3

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        EOF -> AstTokenCategory.EOF
        IDENTIFIER -> AstTokenCategory.IDENTIFIER
        KEYWORD, TYPE_KEYWORD -> AstTokenCategory.KEYWORD
        CONTROL_KEYWORD -> AstTokenCategory.CONTROL_KEYWORD
        SOFT_KEYWORD -> AstTokenCategory.SOFT_KEYWORD
        NUMBER -> AstTokenCategory.NUMBER
        STRING, RAW_STRING, CHAR_LITERAL, INTERP_FORMAT_SPEC -> AstTokenCategory.STRING
        INTERP_START, INTERP_END, INTERP_EXPR_START, INTERP_EXPR_END ->
            AstTokenCategory.STRING_TEMPLATE_DELIMITER
        STRING_ESCAPE -> AstTokenCategory.STRING_ESCAPE
        COMMENT -> AstTokenCategory.COMMENT
        DOC_COMMENT -> AstTokenCategory.DOC_COMMENT
        PREPROCESSOR_DIRECTIVE -> AstTokenCategory.PREPROCESSOR
        OPERATOR, LT, GT, RSHIFT, ASSIGN, TILDE -> AstTokenCategory.OPERATOR
        PUNCTUATION, LPAREN, RPAREN, LBRACKET, RBRACKET, LBRACE, RBRACE,
        LAMBDA_ARROW, SEMICOLON, COMMA, DOT, COLON, QUESTION -> AstTokenCategory.PUNCTUATION
        WHITESPACE -> AstTokenCategory.WHITESPACE
        NEWLINE -> AstTokenCategory.NEWLINE
        else -> AstTokenCategory.INVALID
    }
}
