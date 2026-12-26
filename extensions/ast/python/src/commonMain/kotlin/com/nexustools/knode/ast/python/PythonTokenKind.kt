package com.nexustools.knode.ast.python

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Token kind constants for Python 3.13 lexical analysis.
 */
object PythonTokenKind {
    const val EOF: Int = 0
    const val IDENTIFIER: Int = 1
    const val KEYWORD: Int = 2
    const val CONTROL_KEYWORD: Int = 3
    const val SOFT_KEYWORD: Int = 4
    const val NUMBER: Int = 5
    const val STRING: Int = 6
    const val FSTRING_START: Int = 7
    const val FSTRING_END: Int = 8
    const val FSTRING_EXPR_START: Int = 9
    const val FSTRING_EXPR_END: Int = 10
    const val FSTRING_FORMAT_SPEC: Int = 11
    const val STRING_ESCAPE: Int = 12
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
    const val COLON: Int = 23
    const val COMMA: Int = 24
    const val DOT: Int = 25
    const val ELLIPSIS: Int = 26
    const val SEMICOLON: Int = 27
    const val AT: Int = 28
    const val ARROW: Int = 29
    const val ASSIGN: Int = 30
    const val WALRUS: Int = 31
    const val STAR: Int = 32
    const val DOUBLE_STAR: Int = 33
    const val NEWLINE: Int = 34
    const val INDENT: Int = 35
    const val DEDENT: Int = 36
    const val WHITESPACE: Int = 37
    const val INVALID: Int = 38

    const val FLAG_RAW_STRING: Int = 1 shl 0
    const val FLAG_BYTES_STRING: Int = 1 shl 1
    const val FLAG_TRIPLE_STRING: Int = 1 shl 2
    const val FLAG_FSTRING_SEGMENT: Int = 1 shl 3
    const val FLAG_EXPLICIT_CONTINUATION: Int = 1 shl 4

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        EOF -> AstTokenCategory.EOF
        IDENTIFIER -> AstTokenCategory.IDENTIFIER
        KEYWORD -> AstTokenCategory.KEYWORD
        CONTROL_KEYWORD -> AstTokenCategory.CONTROL_KEYWORD
        SOFT_KEYWORD -> AstTokenCategory.SOFT_KEYWORD
        NUMBER -> AstTokenCategory.NUMBER
        STRING, FSTRING_FORMAT_SPEC -> AstTokenCategory.STRING
        FSTRING_START, FSTRING_END, FSTRING_EXPR_START, FSTRING_EXPR_END ->
            AstTokenCategory.STRING_TEMPLATE_DELIMITER
        STRING_ESCAPE -> AstTokenCategory.STRING_ESCAPE
        COMMENT -> AstTokenCategory.COMMENT
        DOC_COMMENT -> AstTokenCategory.DOC_COMMENT
        OPERATOR, ASSIGN, WALRUS, STAR, DOUBLE_STAR -> AstTokenCategory.OPERATOR
        PUNCTUATION, LPAREN, RPAREN, LBRACKET, RBRACKET, LBRACE, RBRACE,
        COLON, COMMA, DOT, ELLIPSIS, SEMICOLON, AT, ARROW -> AstTokenCategory.PUNCTUATION
        NEWLINE -> AstTokenCategory.NEWLINE
        INDENT, DEDENT, WHITESPACE -> AstTokenCategory.WHITESPACE
        else -> AstTokenCategory.INVALID
    }
}
