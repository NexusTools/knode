package com.nexustools.knode.ast.ruby

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Primitive token kind constants and metadata helpers for the Ruby 3.4 lexer.
 */
object RubyTokenKind {
    const val EOF: Int = 0
    const val INVALID: Int = 1

    const val IDENTIFIER: Int = 2
    const val CONSTANT: Int = 3
    const val IVAR: Int = 4            // @foo
    const val CVAR: Int = 5            // @@foo
    const val GVAR: Int = 6            // $foo
    const val SYMBOL: Int = 7          // :sym
    const val LABEL: Int = 8           // sym:
    const val NUMBER_LITERAL: Int = 9
    const val STRING_LITERAL: Int = 10
    const val STRING_PART: Int = 11
    const val INTERP_START: Int = 12   // #{
    const val INTERP_END: Int = 13     // }
    const val REGEX_LITERAL: Int = 14
    const val PERCENT_LITERAL: Int = 15 // %w[...], %i[...], etc.
    const val HEREDOC_START: Int = 16  // <<~EOF
    const val HEREDOC_BODY: Int = 17
    const val HEREDOC_END: Int = 18
    const val LINE_COMMENT: Int = 19
    const val DOC_BLOCK: Int = 20      // =begin .. =end

    // Keywords
    const val KW_BEGIN_UPPER: Int = 30 // BEGIN
    const val KW_END_UPPER: Int = 31   // END
    const val KW_ALIAS: Int = 32
    const val KW_AND: Int = 33
    const val KW_BEGIN: Int = 34
    const val KW_BREAK: Int = 35
    const val KW_CASE: Int = 36
    const val KW_CLASS: Int = 37
    const val KW_DEF: Int = 38
    const val KW_DEFINED: Int = 39
    const val KW_DO: Int = 40
    const val KW_ELSE: Int = 41
    const val KW_ELSIF: Int = 42
    const val KW_END: Int = 43
    const val KW_ENSURE: Int = 44
    const val KW_FALSE: Int = 45
    const val KW_FOR: Int = 46
    const val KW_IF: Int = 47
    const val KW_IN: Int = 48
    const val KW_MODULE: Int = 49
    const val KW_NEXT: Int = 50
    const val KW_NIL: Int = 51
    const val KW_NOT: Int = 52
    const val KW_OR: Int = 53
    const val KW_REDO: Int = 54
    const val KW_RESCUE: Int = 55
    const val KW_RETRY: Int = 56
    const val KW_RETURN: Int = 57
    const val KW_SELF: Int = 58
    const val KW_SUPER: Int = 59
    const val KW_THEN: Int = 60
    const val KW_TRUE: Int = 61
    const val KW_UNDEF: Int = 62
    const val KW_UNLESS: Int = 63
    const val KW_UNTIL: Int = 64
    const val KW_WHEN: Int = 65
    const val KW_WHILE: Int = 66
    const val KW_YIELD: Int = 67

    // Operators & Punctuation
    const val PLUS: Int = 80
    const val MINUS: Int = 81
    const val STAR: Int = 82
    const val STAR_STAR: Int = 83
    const val SLASH: Int = 84
    const val PERCENT: Int = 85
    const val EQ: Int = 86             // ==
    const val EQQ: Int = 87            // ===
    const val NEQ: Int = 88            // !=
    const val MATCH: Int = 89          // =~
    const val NOT_MATCH: Int = 90      // !~
    const val SPACESHIP: Int = 91      // <=>
    const val LT: Int = 92
    const val GT: Int = 93
    const val LTE: Int = 94
    const val GTE: Int = 95
    const val SHL: Int = 96            // <<
    const val SHR: Int = 97            // >>
    const val ASSIGN: Int = 98
    const val OP_ASSIGN: Int = 99      // +=, -=, ||=, &&=, etc.
    const val LAND: Int = 100          // &&
    const val LOR: Int = 101           // ||
    const val BANG: Int = 102
    const val TILDE: Int = 103
    const val AMP: Int = 104
    const val PIPE: Int = 105
    const val CARET: Int = 106
    const val RANGE_INC: Int = 107     // ..
    const val RANGE_EXC: Int = 108     // ...
    const val HASH_ROCKET: Int = 109   // =>
    const val LAMBDA: Int = 110        // ->
    const val SAFE_NAV: Int = 111      // &.
    const val COLON_COLON: Int = 112   // ::
    const val QUESTION: Int = 113

    const val LPAREN: Int = 120
    const val RPAREN: Int = 121
    const val LBRACK: Int = 122
    const val RBRACK: Int = 123
    const val LBRACE: Int = 124
    const val RBRACE: Int = 125
    const val COMMA: Int = 126
    const val DOT: Int = 127
    const val SEMI: Int = 128
    const val COLON: Int = 129

    const val FLAG_NONE: Int = 0
    const val FLAG_PRECEDED_BY_NEWLINE: Int = 1 shl 0
    const val FLAG_MULTILINE: Int = 1 shl 1
    const val FLAG_UNTERMINATED: Int = 1 shl 2
    const val FLAG_INTERPOLATED: Int = 1 shl 3

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        EOF -> AstTokenCategory.EOF
        INVALID -> AstTokenCategory.INVALID
        IDENTIFIER, IVAR, CVAR, GVAR -> AstTokenCategory.IDENTIFIER
        CONSTANT -> AstTokenCategory.TYPE_IDENTIFIER
        SYMBOL, LABEL -> AstTokenCategory.PROPERTY_IDENTIFIER
        NUMBER_LITERAL -> AstTokenCategory.NUMBER
        STRING_LITERAL, STRING_PART, PERCENT_LITERAL, HEREDOC_START, HEREDOC_BODY, HEREDOC_END -> AstTokenCategory.STRING
        INTERP_START, INTERP_END -> AstTokenCategory.STRING_TEMPLATE_DELIMITER
        REGEX_LITERAL -> AstTokenCategory.REGEX
        LINE_COMMENT -> AstTokenCategory.COMMENT
        DOC_BLOCK -> AstTokenCategory.DOC_COMMENT
        KW_BREAK, KW_CASE, KW_DO, KW_ELSE, KW_ELSIF, KW_END,
        KW_ENSURE, KW_FOR, KW_IF, KW_NEXT, KW_REDO, KW_RESCUE,
        KW_RETRY, KW_RETURN, KW_THEN, KW_UNLESS, KW_UNTIL,
        KW_WHEN, KW_WHILE, KW_YIELD -> AstTokenCategory.CONTROL_KEYWORD
        in KW_BEGIN_UPPER..KW_YIELD -> AstTokenCategory.KEYWORD
        in PLUS..QUESTION -> AstTokenCategory.OPERATOR
        in LPAREN..COLON -> AstTokenCategory.PUNCTUATION
        else -> AstTokenCategory.INVALID
    }
}
