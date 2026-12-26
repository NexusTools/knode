package com.nexustools.knode.ast.php

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Primitive token kind IDs, 9 lexer state constants, and bitmask flags for PHP 7.4-8.5 / kphp.
 */
object PhpTokenKind {
    // 9 PHP Lexer States (stored in AstLineLexState.primaryMode)
    const val STATE_HTML: Int = 0
    const val STATE_PHP_SCRIPT: Int = 1
    const val STATE_HEREDOC: Int = 2
    const val STATE_NOWDOC: Int = 3
    const val STATE_DOUBLE_QUOTE: Int = 4
    const val STATE_BACKTICK: Int = 5
    const val STATE_IN_STRING_PROP: Int = 6
    const val STATE_IN_STRING_VAR: Int = 7
    const val STATE_IN_STRING_EXPR: Int = 8

    // Token flags
    const val CATEGORY_MASK: Int = 0xFF
    const val FLAG_PRECEDED_BY_NEWLINE: Int = 1 shl 8
    const val FLAG_MULTILINE: Int = 1 shl 9
    const val FLAG_UNTERMINATED: Int = 1 shl 10
    const val FLAG_ESCAPED: Int = 1 shl 11
    const val FLAG_DOC_COMMENT: Int = 1 shl 12
    const val FLAG_CASE_INSENSITIVE_KW: Int = 1 shl 13
    const val FLAG_BINARY: Int = 1 shl 14
    const val FLAG_INVALID_OCTAL: Int = 1 shl 15

    // HTML & Tags
    const val INLINE_HTML: Int = 1
    const val OPEN_TAG: Int = 2
    const val OPEN_TAG_ECHO: Int = 3
    const val CLOSE_TAG: Int = 4

    // Identifiers, Variables & Literals
    const val IDENT: Int = 10
    const val QUALIFIED_NAME: Int = 11
    const val VARIABLE: Int = 12
    const val NUMBER: Int = 13
    const val STRING_SINGLE: Int = 14
    const val STRING_PART: Int = 15
    const val STRING_OPEN: Int = 16
    const val STRING_CLOSE: Int = 17
    const val HEREDOC_START: Int = 18
    const val HEREDOC_END: Int = 19
    const val NOWDOC_START: Int = 20
    const val NOWDOC_END: Int = 21
    const val BACKTICK_OPEN: Int = 22
    const val BACKTICK_CLOSE: Int = 23
    const val INTERP_OPEN: Int = 24
    const val INTERP_CLOSE: Int = 25
    const val COMMENT: Int = 26
    const val DOC_COMMENT: Int = 27
    const val INVALID: Int = 28

    // Punctuation & Delimiters
    const val LPAREN: Int = 30
    const val RPAREN: Int = 31
    const val LBRACE: Int = 32
    const val RBRACE: Int = 33
    const val LBRACKET: Int = 34
    const val RBRACKET: Int = 35
    const val SEMI: Int = 36
    const val COMMA: Int = 37
    const val COLON: Int = 38
    const val DOUBLE_COLON: Int = 39
    const val BACKSLASH: Int = 40
    const val ATTR_START: Int = 41
    const val ELLIPSIS: Int = 42
    const val OBJECT_OP: Int = 43
    const val NULLSAFE_OP: Int = 44
    const val DOUBLE_ARROW: Int = 45

    // Operators
    const val ASSIGN: Int = 50
    const val PLUS: Int = 51
    const val MINUS: Int = 52
    const val STAR: Int = 53
    const val STAR_STAR: Int = 54
    const val SLASH: Int = 55
    const val PERCENT: Int = 56
    const val DOT: Int = 57
    const val PLUS_PLUS: Int = 58
    const val MINUS_MINUS: Int = 59
    const val EQ: Int = 60
    const val IDENTICAL: Int = 61
    const val NEQ: Int = 62
    const val NOT_IDENTICAL: Int = 63
    const val SPACESHIP: Int = 64
    const val LT: Int = 65
    const val GT: Int = 66
    const val LTE: Int = 67
    const val GTE: Int = 68
    const val SHL: Int = 69
    const val SHR: Int = 70
    const val AMP: Int = 71
    const val PIPE: Int = 72
    const val CARET: Int = 73
    const val TILDE: Int = 74
    const val BANG: Int = 75
    const val AT: Int = 76
    const val QUESTION: Int = 77
    const val COALESCE: Int = 78
    const val AND_AND: Int = 79
    const val OR_OR: Int = 80
    const val PIPE_OP: Int = 81 // |> PHP 8.5
    const val DOLLAR: Int = 82
    const val PLUS_ASSIGN: Int = 83
    const val MINUS_ASSIGN: Int = 84
    const val STAR_ASSIGN: Int = 85
    const val SLASH_ASSIGN: Int = 86
    const val DOT_ASSIGN: Int = 87
    const val COALESCE_ASSIGN: Int = 88
    const val PERCENT_ASSIGN: Int = 89
    const val STAR_STAR_ASSIGN: Int = 90
    const val AMP_ASSIGN: Int = 91
    const val PIPE_ASSIGN: Int = 92
    const val CARET_ASSIGN: Int = 93
    const val SHL_ASSIGN: Int = 94
    const val SHR_ASSIGN: Int = 95

    // Control Keywords
    const val KW_IF: Int = 100
    const val KW_ELSE: Int = 101
    const val KW_ELSEIF: Int = 102
    const val KW_ENDIF: Int = 103
    const val KW_FOR: Int = 104
    const val KW_ENDFOR: Int = 105
    const val KW_FOREACH: Int = 106
    const val KW_ENDFOREACH: Int = 107
    const val KW_WHILE: Int = 108
    const val KW_ENDWHILE: Int = 109
    const val KW_DO: Int = 110
    const val KW_SWITCH: Int = 111
    const val KW_ENDSWITCH: Int = 112
    const val KW_CASE: Int = 113
    const val KW_DEFAULT: Int = 114
    const val KW_MATCH: Int = 115
    const val KW_BREAK: Int = 116
    const val KW_CONTINUE: Int = 117
    const val KW_RETURN: Int = 118
    const val KW_THROW: Int = 119
    const val KW_TRY: Int = 120
    const val KW_CATCH: Int = 121
    const val KW_FINALLY: Int = 122
    const val KW_YIELD: Int = 123
    const val KW_GOTO: Int = 124

    // Declaration & OOP Keywords
    const val KW_NAMESPACE: Int = 130
    const val KW_USE: Int = 131
    const val KW_AS: Int = 132
    const val KW_CLASS: Int = 133
    const val KW_INTERFACE: Int = 134
    const val KW_TRAIT: Int = 135
    const val KW_ENUM: Int = 136
    const val KW_EXTENDS: Int = 137
    const val KW_IMPLEMENTS: Int = 138
    const val KW_FUNCTION: Int = 139
    const val KW_FN: Int = 140
    const val KW_CONST: Int = 141
    const val KW_PUBLIC: Int = 142
    const val KW_PROTECTED: Int = 143
    const val KW_PRIVATE: Int = 144
    const val KW_STATIC: Int = 145
    const val KW_FINAL: Int = 146
    const val KW_ABSTRACT: Int = 147
    const val KW_READONLY: Int = 148
    const val KW_VAR: Int = 149
    const val KW_NEW: Int = 150
    const val KW_CLONE: Int = 151
    const val KW_INSTANCEOF: Int = 152
    const val KW_GLOBAL: Int = 153
    const val KW_ECHO: Int = 154
    const val KW_PRINT: Int = 155
    const val KW_INCLUDE: Int = 156
    const val KW_INCLUDE_ONCE: Int = 157
    const val KW_REQUIRE: Int = 158
    const val KW_REQUIRE_ONCE: Int = 159
    const val KW_TRUE: Int = 160
    const val KW_FALSE: Int = 161
    const val KW_NULL: Int = 162
    const val KW_AND: Int = 163
    const val KW_OR: Int = 164
    const val KW_XOR: Int = 165
    const val KW_INSTEADOF: Int = 166
    const val KW_CALLABLE: Int = 167
    const val KW_ARRAY: Int = 168
    const val KW_LIST: Int = 169
    const val KW_ISSET: Int = 170
    const val KW_UNSET: Int = 171
    const val KW_EMPTY: Int = 172
    const val KW_SELF: Int = 173
    const val KW_PARENT: Int = 174
    const val KW_SET: Int = 175
    const val KW_GET: Int = 176
    const val KW_DECLARE: Int = 177
    const val KW_ENDDECLARE: Int = 178
    const val KW_EVAL: Int = 179
    const val KW_EXIT: Int = 180
    const val KW_DIE: Int = 181
    const val KW_HALT_COMPILER: Int = 182

    // Magic Constants (PHP 7.4-8.5)
    const val MAGIC_FILE: Int = 190
    const val MAGIC_DIR: Int = 191
    const val MAGIC_LINE: Int = 192
    const val MAGIC_FUNCTION: Int = 193
    const val MAGIC_CLASS: Int = 194
    const val MAGIC_TRAIT: Int = 195
    const val MAGIC_METHOD: Int = 196
    const val MAGIC_NAMESPACE: Int = 197
    const val MAGIC_PROPERTY: Int = 198

    const val EOF: Int = 255

    fun packFlags(category: AstTokenCategory, extraFlags: Int = 0): Int =
        (category.ordinal and CATEGORY_MASK) or extraFlags

    fun packFlagsForKind(kind: Int, extraFlags: Int = 0): Int {
        val catOrd = if (kind in 0..255) CATEGORY_ORDINAL_LUT[kind] else AstTokenCategory.INVALID.ordinal
        return catOrd or extraFlags
    }

    fun categoryFromFlags(flags: Int): AstTokenCategory {
        val ord = flags and CATEGORY_MASK
        val entries = AstTokenCategory.entries
        return if (ord in entries.indices) entries[ord] else AstTokenCategory.INVALID
    }

    private val CATEGORY_ORDINAL_LUT: IntArray = IntArray(256) { k -> categoryOf(k).ordinal }

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        INLINE_HTML -> AstTokenCategory.TAG
        OPEN_TAG, OPEN_TAG_ECHO, CLOSE_TAG -> AstTokenCategory.PREPROCESSOR
        IDENT, QUALIFIED_NAME -> AstTokenCategory.IDENTIFIER
        VARIABLE -> AstTokenCategory.PARAMETER_IDENTIFIER
        NUMBER -> AstTokenCategory.NUMBER
        STRING_SINGLE, STRING_PART, STRING_OPEN, STRING_CLOSE,
        HEREDOC_START, HEREDOC_END, NOWDOC_START, NOWDOC_END,
        BACKTICK_OPEN, BACKTICK_CLOSE -> AstTokenCategory.STRING
        INTERP_OPEN, INTERP_CLOSE -> AstTokenCategory.STRING_TEMPLATE_DELIMITER
        COMMENT -> AstTokenCategory.COMMENT
        DOC_COMMENT -> AstTokenCategory.DOC_COMMENT
        INVALID -> AstTokenCategory.INVALID
        ATTR_START -> AstTokenCategory.ANNOTATION
        LPAREN, RPAREN, LBRACE, RBRACE, LBRACKET, RBRACKET, SEMI, COMMA,
        COLON, DOUBLE_COLON, BACKSLASH, ELLIPSIS, OBJECT_OP, NULLSAFE_OP, DOUBLE_ARROW ->
            AstTokenCategory.PUNCTUATION
        in ASSIGN..SHR_ASSIGN -> AstTokenCategory.OPERATOR
        in KW_IF..KW_GOTO -> AstTokenCategory.CONTROL_KEYWORD
        in KW_NAMESPACE..KW_PARENT -> AstTokenCategory.KEYWORD
        KW_SET, KW_GET -> AstTokenCategory.SOFT_KEYWORD
        in KW_DECLARE..KW_HALT_COMPILER -> AstTokenCategory.KEYWORD
        in MAGIC_FILE..MAGIC_PROPERTY -> AstTokenCategory.KEYWORD
        EOF -> AstTokenCategory.EOF
        else -> AstTokenCategory.IDENTIFIER
    }
}
