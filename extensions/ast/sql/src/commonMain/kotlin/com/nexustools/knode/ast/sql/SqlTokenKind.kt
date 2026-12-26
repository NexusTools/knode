package com.nexustools.knode.ast.sql

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Primitive token kind constants and metadata helpers for the SQL lexer.
 */
object SqlTokenKind {
    const val EOF: Int = 0
    const val INVALID: Int = 1

    const val IDENTIFIER: Int = 2
    const val QUOTED_IDENTIFIER: Int = 3 // "name", `name`, [name]
    const val NUMBER_LITERAL: Int = 4
    const val STRING_LITERAL: Int = 5    // '...', E'...'
    const val DOLLAR_STRING: Int = 6     // $tag$...$tag$, $$...$$
    const val PARAMETER: Int = 7         // $1, :name, @var, ?
    const val LINE_COMMENT: Int = 8      // -- ... or # ...
    const val BLOCK_COMMENT: Int = 9     // /* ... */

    // Keywords (case-insensitive)
    const val KW_CREATE: Int = 20
    const val KW_ALTER: Int = 21
    const val KW_DROP: Int = 22
    const val KW_TRUNCATE: Int = 23
    const val KW_TABLE: Int = 24
    const val KW_VIEW: Int = 25
    const val KW_MATERIALIZED: Int = 26
    const val KW_INDEX: Int = 27
    const val KW_TRIGGER: Int = 28
    const val KW_FUNCTION: Int = 29
    const val KW_PROCEDURE: Int = 30
    const val KW_SCHEMA: Int = 31
    const val KW_DATABASE: Int = 32
    const val KW_EXTENSION: Int = 33
    const val KW_IF: Int = 34
    const val KW_NOT: Int = 35
    const val KW_EXISTS: Int = 36
    const val KW_OR: Int = 37
    const val KW_REPLACE: Int = 38
    const val KW_TEMP: Int = 39
    const val KW_TEMPORARY: Int = 40
    const val KW_UNIQUE: Int = 41
    const val KW_PRIMARY: Int = 42
    const val KW_FOREIGN: Int = 43
    const val KW_KEY: Int = 44
    const val KW_REFERENCES: Int = 45
    const val KW_CONSTRAINT: Int = 46
    const val KW_CHECK: Int = 47
    const val KW_DEFAULT: Int = 48
    const val KW_NULL: Int = 49
    const val KW_ADD: Int = 50
    const val KW_COLUMN: Int = 51
    const val KW_RENAME: Int = 52
    const val KW_TO: Int = 53
    const val KW_CASCADE: Int = 54
    const val KW_RESTRICT: Int = 55
    const val KW_RETURNS: Int = 56
    const val KW_LANGUAGE: Int = 57
    const val KW_BEFORE: Int = 58
    const val KW_AFTER: Int = 59
    const val KW_INSTEAD: Int = 60
    const val KW_OF: Int = 61
    const val KW_EACH: Int = 62
    const val KW_ROW: Int = 63
    const val KW_FOR: Int = 64
    const val KW_BEGIN: Int = 65
    const val KW_END: Int = 66

    const val KW_WITH: Int = 70
    const val KW_RECURSIVE: Int = 71
    const val KW_SELECT: Int = 72
    const val KW_DISTINCT: Int = 73
    const val KW_ALL: Int = 74
    const val KW_FROM: Int = 75
    const val KW_AS: Int = 76
    const val KW_JOIN: Int = 77
    const val KW_INNER: Int = 78
    const val KW_LEFT: Int = 79
    const val KW_RIGHT: Int = 80
    const val KW_FULL: Int = 81
    const val KW_OUTER: Int = 82
    const val KW_CROSS: Int = 83
    const val KW_NATURAL: Int = 84
    const val KW_ON: Int = 85
    const val KW_USING: Int = 86
    const val KW_WHERE: Int = 87
    const val KW_GROUP: Int = 88
    const val KW_BY: Int = 89
    const val KW_HAVING: Int = 90
    const val KW_WINDOW: Int = 91
    const val KW_ORDER: Int = 92
    const val KW_ASC: Int = 93
    const val KW_DESC: Int = 94
    const val KW_LIMIT: Int = 95
    const val KW_OFFSET: Int = 96
    const val KW_UNION: Int = 97
    const val KW_INTERSECT: Int = 98
    const val KW_EXCEPT: Int = 99

    const val KW_INSERT: Int = 100
    const val KW_INTO: Int = 101
    const val KW_VALUES: Int = 102
    const val KW_UPDATE: Int = 103
    const val KW_SET: Int = 104
    const val KW_DELETE: Int = 105
    const val KW_MERGE: Int = 106
    const val KW_WHEN: Int = 107
    const val KW_MATCHED: Int = 108
    const val KW_THEN: Int = 109
    const val KW_ELSE: Int = 110
    const val KW_CASE: Int = 111
    const val KW_RETURNING: Int = 112
    const val KW_CONFLICT: Int = 113
    const val KW_DO: Int = 114
    const val KW_NOTHING: Int = 115

    const val KW_OVER: Int = 120
    const val KW_PARTITION: Int = 121
    const val KW_ROWS: Int = 122
    const val KW_RANGE: Int = 123
    const val KW_UNBOUNDED: Int = 124
    const val KW_PRECEDING: Int = 125
    const val KW_FOLLOWING: Int = 126
    const val KW_CURRENT: Int = 127
    const val KW_AND: Int = 128
    const val KW_IN: Int = 129
    const val KW_IS: Int = 130
    const val KW_LIKE: Int = 131
    const val KW_ILIKE: Int = 132
    const val KW_BETWEEN: Int = 133
    const val KW_CAST: Int = 134
    const val KW_TRUE: Int = 135
    const val KW_FALSE: Int = 136
    const val KW_ONLY: Int = 137
    const val KW_FETCH: Int = 138
    const val KW_NEXT: Int = 139

    // Operators & Punctuation
    const val PLUS: Int = 150
    const val MINUS: Int = 151
    const val STAR: Int = 152
    const val SLASH: Int = 153
    const val PERCENT: Int = 154
    const val CONCAT: Int = 155        // ||
    const val TYPECAST: Int = 156      // ::
    const val JSON_ARROW: Int = 157    // ->
    const val JSON_TEXT: Int = 158     // ->>
    const val JSON_PATH: Int = 159     // #> / #>>
    const val EQ: Int = 160
    const val NEQ: Int = 161           // <> or !=
    const val LT: Int = 162
    const val GT: Int = 163
    const val LTE: Int = 164
    const val GTE: Int = 165
    const val ASSIGN: Int = 166        // :=

    const val LPAREN: Int = 180
    const val RPAREN: Int = 181
    const val LBRACK: Int = 182
    const val RBRACK: Int = 183
    const val COMMA: Int = 184
    const val DOT: Int = 185
    const val SEMI: Int = 186

    const val FLAG_NONE: Int = 0
    const val FLAG_MULTILINE: Int = 1 shl 1
    const val FLAG_UNTERMINATED: Int = 1 shl 2

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        EOF -> AstTokenCategory.EOF
        INVALID -> AstTokenCategory.INVALID
        IDENTIFIER, QUOTED_IDENTIFIER -> AstTokenCategory.IDENTIFIER
        NUMBER_LITERAL -> AstTokenCategory.NUMBER
        STRING_LITERAL, DOLLAR_STRING -> AstTokenCategory.STRING
        PARAMETER -> AstTokenCategory.PARAMETER_IDENTIFIER
        LINE_COMMENT, BLOCK_COMMENT -> AstTokenCategory.COMMENT
        KW_WHEN, KW_THEN, KW_ELSE, KW_CASE, KW_BEGIN, KW_END, KW_IF, KW_DO -> AstTokenCategory.CONTROL_KEYWORD
        in KW_CREATE..KW_NEXT -> AstTokenCategory.KEYWORD
        in PLUS..ASSIGN -> AstTokenCategory.OPERATOR
        in LPAREN..SEMI -> AstTokenCategory.PUNCTUATION
        else -> AstTokenCategory.INVALID
    }
}
