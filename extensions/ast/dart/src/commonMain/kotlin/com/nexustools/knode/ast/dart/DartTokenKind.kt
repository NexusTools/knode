package com.nexustools.knode.ast.dart

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Primitive token kind constants and metadata helpers for the Dart 3.7 lexer.
 */
object DartTokenKind {
    const val EOF: Int = 0
    const val INVALID: Int = 1

    const val IDENTIFIER: Int = 2
    const val NUMBER_LITERAL: Int = 3
    const val STRING_LITERAL: Int = 4
    const val STRING_PART: Int = 5
    const val INTERP_START: Int = 6   // ${ or $
    const val INTERP_END: Int = 7     // } closing ${...}
    const val LINE_COMMENT: Int = 8
    const val DOC_COMMENT: Int = 9
    const val BLOCK_COMMENT: Int = 10

    // Keywords & contextual modifiers (Dart 3.7)
    const val KW_ABSTRACT: Int = 20
    const val KW_AS: Int = 21
    const val KW_ASSERT: Int = 22
    const val KW_ASYNC: Int = 23
    const val KW_AWAIT: Int = 24
    const val KW_BASE: Int = 25
    const val KW_BREAK: Int = 26
    const val KW_CASE: Int = 27
    const val KW_CATCH: Int = 28
    const val KW_CLASS: Int = 29
    const val KW_CONST: Int = 30
    const val KW_CONTINUE: Int = 31
    const val KW_COVARIANT: Int = 32
    const val KW_DEFAULT: Int = 33
    const val KW_DEFERRED: Int = 34
    const val KW_DO: Int = 35
    const val KW_DYNAMIC: Int = 36
    const val KW_ELSE: Int = 37
    const val KW_ENUM: Int = 38
    const val KW_EXPORT: Int = 39
    const val KW_EXTENDS: Int = 40
    const val KW_EXTENSION: Int = 41
    const val KW_EXTERNAL: Int = 42
    const val KW_FACTORY: Int = 43
    const val KW_FALSE: Int = 44
    const val KW_FINAL: Int = 45
    const val KW_FINALLY: Int = 46
    const val KW_FOR: Int = 47
    const val KW_FUNCTION: Int = 48
    const val KW_GET: Int = 49
    const val KW_HIDE: Int = 50
    const val KW_IF: Int = 51
    const val KW_IMPLEMENTS: Int = 52
    const val KW_IMPORT: Int = 53
    const val KW_IN: Int = 54
    const val KW_INTERFACE: Int = 55
    const val KW_IS: Int = 56
    const val KW_LATE: Int = 57
    const val KW_LIBRARY: Int = 58
    const val KW_MIXIN: Int = 59
    const val KW_NEW: Int = 60
    const val KW_NULL: Int = 61
    const val KW_ON: Int = 62
    const val KW_OPERATOR: Int = 63
    const val KW_PART: Int = 64
    const val KW_REQUIRED: Int = 65
    const val KW_RETHROW: Int = 66
    const val KW_RETURN: Int = 67
    const val KW_SEALED: Int = 68
    const val KW_SET: Int = 69
    const val KW_SHOW: Int = 70
    const val KW_STATIC: Int = 71
    const val KW_SUPER: Int = 72
    const val KW_SWITCH: Int = 73
    const val KW_SYNC: Int = 74
    const val KW_THIS: Int = 75
    const val KW_THROW: Int = 76
    const val KW_TRUE: Int = 77
    const val KW_TRY: Int = 78
    const val KW_TYPE: Int = 79
    const val KW_TYPEDEF: Int = 80
    const val KW_VAR: Int = 81
    const val KW_VOID: Int = 82
    const val KW_WHEN: Int = 83
    const val KW_WHILE: Int = 84
    const val KW_WITH: Int = 85
    const val KW_YIELD: Int = 86
    const val KW_OF: Int = 87

    // Operators & Punctuation
    const val PLUS: Int = 100
    const val MINUS: Int = 101
    const val STAR: Int = 102
    const val SLASH: Int = 103
    const val TILDE_SLASH: Int = 104   // ~/
    const val PERCENT: Int = 105
    const val PLUS_PLUS: Int = 106
    const val MINUS_MINUS: Int = 107
    const val EQ: Int = 108            // ==
    const val NEQ: Int = 109           // !=
    const val LT: Int = 110
    const val GT: Int = 111
    const val LTE: Int = 112
    const val GTE: Int = 113
    const val ASSIGN: Int = 114
    const val PLUS_ASSIGN: Int = 115
    const val MINUS_ASSIGN: Int = 116
    const val STAR_ASSIGN: Int = 117
    const val SLASH_ASSIGN: Int = 118
    const val TILDE_SLASH_ASSIGN: Int = 119 // ~/=
    const val PERCENT_ASSIGN: Int = 120
    const val QUESTION_QUESTION_ASSIGN: Int = 121 // ??=
    const val AMP_ASSIGN: Int = 122
    const val PIPE_ASSIGN: Int = 123
    const val CARET_ASSIGN: Int = 124
    const val SHL_ASSIGN: Int = 125
    const val SHR_ASSIGN: Int = 126
    const val USHR_ASSIGN: Int = 127
    const val LAND: Int = 128          // &&
    const val LOR: Int = 129           // ||
    const val BANG: Int = 130          // !
    const val TILDE: Int = 131         // ~
    const val AMP: Int = 132           // &
    const val PIPE: Int = 133          // |
    const val CARET: Int = 134         // ^
    const val SHL: Int = 135           // <<
    const val SHR: Int = 136           // >>
    const val USHR: Int = 137          // >>>
    const val QUESTION: Int = 138      // ?
    const val QUESTION_DOT: Int = 139  // ?.
    const val QUESTION_CASCADE: Int = 140 // ?..
    const val QUESTION_QUESTION: Int = 141 // ??
    const val CASCADE: Int = 142       // ..
    const val SPREAD: Int = 143        // ...
    const val SPREAD_NULL: Int = 144   // ...?
    const val ARROW: Int = 145         // =>

    const val LPAREN: Int = 160
    const val RPAREN: Int = 161
    const val LBRACK: Int = 162
    const val RBRACK: Int = 163
    const val LBRACE: Int = 164
    const val RBRACE: Int = 165
    const val COMMA: Int = 166
    const val DOT: Int = 167
    const val SEMI: Int = 168
    const val COLON: Int = 169
    const val AT: Int = 170
    const val HASH: Int = 171

    const val FLAG_NONE: Int = 0
    const val FLAG_PRECEDED_BY_NEWLINE: Int = 1 shl 0
    const val FLAG_MULTILINE: Int = 1 shl 1
    const val FLAG_UNTERMINATED: Int = 1 shl 2
    const val FLAG_RAW_STRING: Int = 1 shl 3
    const val FLAG_TRIPLE_QUOTE: Int = 1 shl 4

    fun isKeyword(kind: Int): Boolean = kind in KW_ABSTRACT..KW_OF

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        EOF -> AstTokenCategory.EOF
        INVALID -> AstTokenCategory.INVALID
        IDENTIFIER -> AstTokenCategory.IDENTIFIER
        NUMBER_LITERAL -> AstTokenCategory.NUMBER
        STRING_LITERAL, STRING_PART -> AstTokenCategory.STRING
        INTERP_START, INTERP_END -> AstTokenCategory.STRING_TEMPLATE_DELIMITER
        LINE_COMMENT, BLOCK_COMMENT -> AstTokenCategory.COMMENT
        DOC_COMMENT -> AstTokenCategory.DOC_COMMENT
        AT -> AstTokenCategory.ANNOTATION
        KW_AWAIT, KW_BREAK, KW_CASE, KW_CATCH, KW_CONTINUE,
        KW_DEFAULT, KW_DO, KW_ELSE, KW_FINALLY, KW_FOR,
        KW_IF, KW_RETHROW, KW_RETURN, KW_SWITCH, KW_THROW,
        KW_TRY, KW_WHEN, KW_WHILE, KW_YIELD -> AstTokenCategory.CONTROL_KEYWORD
        in KW_ABSTRACT..KW_OF -> AstTokenCategory.KEYWORD
        in PLUS..ARROW -> AstTokenCategory.OPERATOR
        in LPAREN..HASH -> AstTokenCategory.PUNCTUATION
        else -> AstTokenCategory.INVALID
    }
}
