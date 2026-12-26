package com.nexustools.knode.ast.swift

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Primitive token kind IDs and bitmask flags for Swift 6.
 */
object SwiftTokenKind {
    const val CATEGORY_MASK: Int = 0xFF
    const val FLAG_PRECEDED_BY_NEWLINE: Int = 1 shl 8
    const val FLAG_MULTILINE: Int = 1 shl 9
    const val FLAG_UNTERMINATED: Int = 1 shl 10
    const val FLAG_ESCAPED: Int = 1 shl 11
    const val FLAG_DOC_COMMENT: Int = 1 shl 12
    const val FLAG_RAW_STRING: Int = 1 shl 13
    const val FLAG_BACKTICK_IDENT: Int = 1 shl 14

    const val IDENT: Int = 1
    const val DOLLAR_IDENT: Int = 2
    const val NUMBER: Int = 3
    const val STRING_OPEN: Int = 4
    const val STRING_CLOSE: Int = 5
    const val STRING_PART: Int = 6
    const val MULTILINE_STRING_OPEN: Int = 7
    const val MULTILINE_STRING_CLOSE: Int = 8
    const val INTERP_OPEN: Int = 9
    const val INTERP_CLOSE: Int = 10
    const val REGEX: Int = 11
    const val COMMENT: Int = 12
    const val DOC_COMMENT: Int = 13
    const val DIRECTIVE: Int = 14
    const val INVALID: Int = 15

    // Punctuation & Delimiters
    const val LPAREN: Int = 20
    const val RPAREN: Int = 21
    const val LBRACE: Int = 22
    const val RBRACE: Int = 23
    const val LBRACKET: Int = 24
    const val RBRACKET: Int = 25
    const val SEMI: Int = 26
    const val COMMA: Int = 27
    const val DOT: Int = 28
    const val COLON: Int = 29
    const val AT: Int = 30
    const val HASH: Int = 31
    const val ARROW: Int = 32
    const val ELLIPSIS: Int = 33
    const val HALF_OPEN_RANGE: Int = 34
    const val QUESTION: Int = 35
    const val BANG: Int = 36
    const val NIL_COALESCE: Int = 37

    // Operators
    const val ASSIGN: Int = 40
    const val PLUS: Int = 41
    const val MINUS: Int = 42
    const val STAR: Int = 43
    const val SLASH: Int = 44
    const val PERCENT: Int = 45
    const val EQ: Int = 46
    const val NEQ: Int = 47
    const val IDENTICAL: Int = 48
    const val NOT_IDENTICAL: Int = 49
    const val LT: Int = 50
    const val GT: Int = 51
    const val LTE: Int = 52
    const val GTE: Int = 53
    const val AMP: Int = 54
    const val PIPE: Int = 55
    const val CARET: Int = 56
    const val TILDE: Int = 57
    const val AND_AND: Int = 58
    const val OR_OR: Int = 59
    const val PLUS_ASSIGN: Int = 60
    const val MINUS_ASSIGN: Int = 61
    const val STAR_ASSIGN: Int = 62
    const val SLASH_ASSIGN: Int = 63

    // Control Keywords
    const val KW_IF: Int = 100
    const val KW_ELSE: Int = 101
    const val KW_SWITCH: Int = 102
    const val KW_CASE: Int = 103
    const val KW_DEFAULT: Int = 104
    const val KW_FOR: Int = 105
    const val KW_IN: Int = 106
    const val KW_WHILE: Int = 107
    const val KW_REPEAT: Int = 108
    const val KW_GUARD: Int = 109
    const val KW_DEFER: Int = 110
    const val KW_DO: Int = 111
    const val KW_CATCH: Int = 112
    const val KW_THROW: Int = 113
    const val KW_THROWS: Int = 114
    const val KW_RETHROWS: Int = 115
    const val KW_TRY: Int = 116
    const val KW_BREAK: Int = 117
    const val KW_CONTINUE: Int = 118
    const val KW_RETURN: Int = 119
    const val KW_FALLTHROUGH: Int = 120
    const val KW_AWAIT: Int = 121

    // Declaration & Type Keywords
    const val KW_IMPORT: Int = 130
    const val KW_ACTOR: Int = 131
    const val KW_STRUCT: Int = 132
    const val KW_CLASS: Int = 133
    const val KW_ENUM: Int = 134
    const val KW_PROTOCOL: Int = 135
    const val KW_EXTENSION: Int = 136
    const val KW_FUNC: Int = 137
    const val KW_INIT: Int = 138
    const val KW_DEINIT: Int = 139
    const val KW_SUBSCRIPT: Int = 140
    const val KW_TYPEALIAS: Int = 141
    const val KW_ASSOCIATEDTYPE: Int = 142
    const val KW_LET: Int = 143
    const val KW_VAR: Int = 144
    const val KW_OPERATOR: Int = 145
    const val KW_PRECEDENCEGROUP: Int = 146
    const val KW_MACRO: Int = 147
    const val KW_ASYNC: Int = 148
    const val KW_PUBLIC: Int = 149
    const val KW_PACKAGE: Int = 150
    const val KW_INTERNAL: Int = 151
    const val KW_FILEPRIVATE: Int = 152
    const val KW_PRIVATE: Int = 153
    const val KW_OPEN: Int = 154
    const val KW_FINAL: Int = 155
    const val KW_STATIC: Int = 156
    const val KW_OVERRIDE: Int = 157
    const val KW_MUTATING: Int = 158
    const val KW_NONMUTATING: Int = 159
    const val KW_REQUIRED: Int = 160
    const val KW_CONVENIENCE: Int = 161
    const val KW_INDIRECT: Int = 162
    const val KW_WEAK: Int = 163
    const val KW_UNOWNED: Int = 164
    const val KW_LAZY: Int = 165
    const val KW_INOUT: Int = 166
    const val KW_SOME: Int = 167
    const val KW_ANY: Int = 168
    const val KW_SENDING: Int = 169
    const val KW_BORROWING: Int = 170
    const val KW_CONSUMING: Int = 171
    const val KW_NONISOLATED: Int = 172
    const val KW_ISOLATED: Int = 173
    const val KW_DISTRIBUTED: Int = 174
    const val KW_WHERE: Int = 175
    const val KW_AS: Int = 176
    const val KW_IS: Int = 177
    const val KW_SELF: Int = 178
    const val KW_CAP_SELF: Int = 179
    const val KW_SUPER: Int = 180
    const val KW_NIL: Int = 181
    const val KW_TRUE: Int = 182
    const val KW_FALSE: Int = 183
    const val KW_GET: Int = 184
    const val KW_SET: Int = 185
    const val KW_WILLSET: Int = 186
    const val KW_DIDSET: Int = 187

    const val EOF: Int = 255

    fun packFlags(category: AstTokenCategory, extraFlags: Int = 0): Int =
        (category.ordinal and CATEGORY_MASK) or extraFlags

    fun categoryFromFlags(flags: Int): AstTokenCategory {
        val ord = flags and CATEGORY_MASK
        val entries = AstTokenCategory.entries
        return if (ord in entries.indices) entries[ord] else AstTokenCategory.INVALID
    }

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        IDENT -> AstTokenCategory.IDENTIFIER
        DOLLAR_IDENT -> AstTokenCategory.PARAMETER_IDENTIFIER
        NUMBER -> AstTokenCategory.NUMBER
        STRING_OPEN, STRING_CLOSE, STRING_PART, MULTILINE_STRING_OPEN, MULTILINE_STRING_CLOSE -> AstTokenCategory.STRING
        INTERP_OPEN, INTERP_CLOSE -> AstTokenCategory.STRING_TEMPLATE_DELIMITER
        REGEX -> AstTokenCategory.REGEX
        COMMENT -> AstTokenCategory.COMMENT
        DOC_COMMENT -> AstTokenCategory.DOC_COMMENT
        DIRECTIVE -> AstTokenCategory.PREPROCESSOR
        INVALID -> AstTokenCategory.INVALID
        AT -> AstTokenCategory.ANNOTATION
        LPAREN, RPAREN, LBRACE, RBRACE, LBRACKET, RBRACKET, SEMI, COMMA, DOT, COLON, HASH, ARROW, QUESTION ->
            AstTokenCategory.PUNCTUATION
        in ASSIGN..SLASH_ASSIGN, ELLIPSIS, HALF_OPEN_RANGE, NIL_COALESCE, BANG -> AstTokenCategory.OPERATOR
        in KW_IF..KW_AWAIT -> AstTokenCategory.CONTROL_KEYWORD
        in KW_IMPORT..KW_FALSE -> AstTokenCategory.KEYWORD
        in KW_GET..KW_DIDSET -> AstTokenCategory.SOFT_KEYWORD
        EOF -> AstTokenCategory.EOF
        else -> AstTokenCategory.IDENTIFIER
    }
}
