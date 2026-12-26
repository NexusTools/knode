package com.nexustools.knode.ast.go

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Primitive token kind constants and metadata helpers for the Go 1.24 lexer.
 */
object GoTokenKind {
    const val EOF: Int = 0
    const val INVALID: Int = 1

    // Identifiers and Literals
    const val IDENTIFIER: Int = 2
    const val INT_LITERAL: Int = 3
    const val FLOAT_LITERAL: Int = 4
    const val IMAG_LITERAL: Int = 5
    const val RUNE_LITERAL: Int = 6
    const val STRING_LITERAL: Int = 7
    const val RAW_STRING_LITERAL: Int = 8

    // Comments
    const val LINE_COMMENT: Int = 9
    const val BLOCK_COMMENT: Int = 10

    // Keywords (Go 1.24 — all 25 keywords)
    const val KW_BREAK: Int = 20
    const val KW_CASE: Int = 21
    const val KW_CHAN: Int = 22
    const val KW_CONST: Int = 23
    const val KW_CONTINUE: Int = 24
    const val KW_DEFAULT: Int = 25
    const val KW_DEFER: Int = 26
    const val KW_ELSE: Int = 27
    const val KW_FALLTHROUGH: Int = 28
    const val KW_FOR: Int = 29
    const val KW_FUNC: Int = 30
    const val KW_GO: Int = 31
    const val KW_GOTO: Int = 32
    const val KW_IF: Int = 33
    const val KW_IMPORT: Int = 34
    const val KW_INTERFACE: Int = 35
    const val KW_MAP: Int = 36
    const val KW_PACKAGE: Int = 37
    const val KW_RANGE: Int = 38
    const val KW_RETURN: Int = 39
    const val KW_SELECT: Int = 40
    const val KW_STRUCT: Int = 41
    const val KW_SWITCH: Int = 42
    const val KW_TYPE: Int = 43
    const val KW_VAR: Int = 44

    // Operators & Punctuation
    const val PLUS: Int = 60          // +
    const val MINUS: Int = 61         // -
    const val STAR: Int = 62          // *
    const val SLASH: Int = 63         // /
    const val PERCENT: Int = 64       // %
    const val AMP: Int = 65           // &
    const val PIPE: Int = 66          // |
    const val CARET: Int = 67         // ^
    const val SHL: Int = 68           // <<
    const val SHR: Int = 69           // >>
    const val AMP_CARET: Int = 70     // &^
    const val PLUS_ASSIGN: Int = 71   // +=
    const val MINUS_ASSIGN: Int = 72  // -=
    const val STAR_ASSIGN: Int = 73   // *=
    const val SLASH_ASSIGN: Int = 74  // /=
    const val PERCENT_ASSIGN: Int = 75 // %=
    const val AMP_ASSIGN: Int = 76    // &=
    const val PIPE_ASSIGN: Int = 77   // |=
    const val CARET_ASSIGN: Int = 78  // ^=
    const val SHL_ASSIGN: Int = 79    // <<=
    const val SHR_ASSIGN: Int = 80    // >>=
    const val AMP_CARET_ASSIGN: Int = 81 // &^=
    const val LAND: Int = 82          // &&
    const val LOR: Int = 83           // ||
    const val ARROW: Int = 84         // <-
    const val INC: Int = 85           // ++
    const val DEC: Int = 86           // --
    const val EQ: Int = 87            // ==
    const val LT: Int = 88            // <
    const val GT: Int = 89            // >
    const val ASSIGN: Int = 90        // =
    const val BANG: Int = 91          // !
    const val NEQ: Int = 92           // !=
    const val LTE: Int = 93           // <=
    const val GTE: Int = 94           // >=
    const val DEFINE: Int = 95        // :=
    const val ELLIPSIS: Int = 96      // ...
    const val TILDE: Int = 97         // ~

    const val LPAREN: Int = 100       // (
    const val RPAREN: Int = 101       // )
    const val LBRACK: Int = 102       // [
    const val RBRACK: Int = 103       // ]
    const val LBRACE: Int = 104       // {
    const val RBRACE: Int = 105       // }
    const val COMMA: Int = 106        // ,
    const val DOT: Int = 107          // .
    const val SEMI: Int = 108         // ;
    const val COLON: Int = 109        // :

    // Token flags
    const val FLAG_NONE: Int = 0
    const val FLAG_PRECEDED_BY_NEWLINE: Int = 1 shl 0
    const val FLAG_MULTILINE: Int = 1 shl 1
    const val FLAG_UNTERMINATED: Int = 1 shl 2
    const val FLAG_ASI_END: Int = 1 shl 3

    fun isKeyword(kind: Int): Boolean = kind in KW_BREAK..KW_VAR

    fun canEndStatementAsi(kind: Int): Boolean = when (kind) {
        IDENTIFIER,
        INT_LITERAL,
        FLOAT_LITERAL,
        IMAG_LITERAL,
        RUNE_LITERAL,
        STRING_LITERAL,
        RAW_STRING_LITERAL,
        KW_BREAK,
        KW_CONTINUE,
        KW_FALLTHROUGH,
        KW_RETURN,
        INC,
        DEC,
        RPAREN,
        RBRACK,
        RBRACE -> true
        else -> false
    }

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        EOF -> AstTokenCategory.EOF
        INVALID -> AstTokenCategory.INVALID
        IDENTIFIER -> AstTokenCategory.IDENTIFIER
        INT_LITERAL, FLOAT_LITERAL, IMAG_LITERAL -> AstTokenCategory.NUMBER
        RUNE_LITERAL, STRING_LITERAL, RAW_STRING_LITERAL -> AstTokenCategory.STRING
        LINE_COMMENT, BLOCK_COMMENT -> AstTokenCategory.COMMENT
        KW_BREAK, KW_CASE, KW_CONTINUE, KW_DEFAULT, KW_DEFER,
        KW_ELSE, KW_FALLTHROUGH, KW_FOR, KW_GO, KW_GOTO,
        KW_IF, KW_RETURN, KW_SELECT, KW_SWITCH -> AstTokenCategory.CONTROL_KEYWORD
        in KW_BREAK..KW_VAR -> AstTokenCategory.KEYWORD
        in PLUS..TILDE -> AstTokenCategory.OPERATOR
        in LPAREN..COLON -> AstTokenCategory.PUNCTUATION
        else -> AstTokenCategory.INVALID
    }

    fun nameOf(kind: Int): String = when (kind) {
        EOF -> "EOF"
        INVALID -> "INVALID"
        IDENTIFIER -> "IDENTIFIER"
        INT_LITERAL -> "INT_LITERAL"
        FLOAT_LITERAL -> "FLOAT_LITERAL"
        IMAG_LITERAL -> "IMAG_LITERAL"
        RUNE_LITERAL -> "RUNE_LITERAL"
        STRING_LITERAL -> "STRING_LITERAL"
        RAW_STRING_LITERAL -> "RAW_STRING_LITERAL"
        LINE_COMMENT -> "LINE_COMMENT"
        BLOCK_COMMENT -> "BLOCK_COMMENT"
        KW_BREAK -> "break"
        KW_CASE -> "case"
        KW_CHAN -> "chan"
        KW_CONST -> "const"
        KW_CONTINUE -> "continue"
        KW_DEFAULT -> "default"
        KW_DEFER -> "defer"
        KW_ELSE -> "else"
        KW_FALLTHROUGH -> "fallthrough"
        KW_FOR -> "for"
        KW_FUNC -> "func"
        KW_GO -> "go"
        KW_GOTO -> "goto"
        KW_IF -> "if"
        KW_IMPORT -> "import"
        KW_INTERFACE -> "interface"
        KW_MAP -> "map"
        KW_PACKAGE -> "package"
        KW_RANGE -> "range"
        KW_RETURN -> "return"
        KW_SELECT -> "select"
        KW_STRUCT -> "struct"
        KW_SWITCH -> "switch"
        KW_TYPE -> "type"
        KW_VAR -> "var"
        ARROW -> "<-"
        DEFINE -> ":="
        ELLIPSIS -> "..."
        LPAREN -> "("
        RPAREN -> ")"
        LBRACK -> "["
        RBRACK -> "]"
        LBRACE -> "{"
        RBRACE -> "}"
        COMMA -> ","
        DOT -> "."
        SEMI -> ";"
        COLON -> ":"
        else -> "TOKEN_$kind"
    }
}
