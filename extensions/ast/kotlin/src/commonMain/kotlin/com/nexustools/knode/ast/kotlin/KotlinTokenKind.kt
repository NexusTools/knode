package com.nexustools.knode.ast.kotlin

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Primitive token kind IDs and bitmask flags for Kotlin 2.5 / `.kts` / GenericUI DSL.
 */
object KotlinTokenKind {
    const val CATEGORY_MASK: Int = 0xFF
    const val FLAG_PRECEDED_BY_NEWLINE: Int = 1 shl 8
    const val FLAG_MULTILINE: Int = 1 shl 9
    const val FLAG_UNTERMINATED: Int = 1 shl 10
    const val FLAG_ESCAPED: Int = 1 shl 11
    const val FLAG_DOC_COMMENT: Int = 1 shl 12
    const val FLAG_RAW_STRING: Int = 1 shl 13
    const val FLAG_BACKTICK_IDENT: Int = 1 shl 14

    // Literals, Identifiers, Comments
    const val IDENT: Int = 1
    const val NUMBER: Int = 2
    const val CHAR: Int = 3
    const val STRING_OPEN: Int = 4
    const val STRING_CLOSE: Int = 5
    const val STRING_PART: Int = 6
    const val RAW_STRING_OPEN: Int = 7
    const val RAW_STRING_CLOSE: Int = 8
    const val TEMPLATE_IDENT: Int = 9
    const val TEMPLATE_EXPR_START: Int = 10
    const val TEMPLATE_EXPR_END: Int = 11
    const val COMMENT: Int = 12
    const val DOC_COMMENT: Int = 13
    const val SHEBANG: Int = 14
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
    const val DOUBLE_COLON: Int = 30
    const val AT: Int = 31
    const val ARROW: Int = 32
    const val DOUBLE_ARROW: Int = 33
    const val RANGE: Int = 34
    const val RANGE_UNTIL: Int = 35
    const val SAFE_CALL: Int = 36
    const val ELVIS: Int = 37
    const val NOT_NULL: Int = 38

    // Operators
    const val ASSIGN: Int = 40
    const val PLUS: Int = 41
    const val MINUS: Int = 42
    const val STAR: Int = 43
    const val SLASH: Int = 44
    const val PERCENT: Int = 45
    const val PLUS_PLUS: Int = 46
    const val MINUS_MINUS: Int = 47
    const val EQ: Int = 48
    const val NEQ: Int = 49
    const val REF_EQ: Int = 50
    const val REF_NEQ: Int = 51
    const val LT: Int = 52
    const val GT: Int = 53
    const val LTE: Int = 54
    const val GTE: Int = 55
    const val BANG: Int = 56
    const val QUESTION: Int = 57
    const val AND_AND: Int = 58
    const val OR_OR: Int = 59
    const val PLUS_ASSIGN: Int = 60
    const val MINUS_ASSIGN: Int = 61
    const val STAR_ASSIGN: Int = 62
    const val SLASH_ASSIGN: Int = 63
    const val PERCENT_ASSIGN: Int = 64

    // Control Keywords
    const val KW_IF: Int = 100
    const val KW_ELSE: Int = 101
    const val KW_WHEN: Int = 102
    const val KW_FOR: Int = 103
    const val KW_WHILE: Int = 104
    const val KW_DO: Int = 105
    const val KW_RETURN: Int = 106
    const val KW_BREAK: Int = 107
    const val KW_CONTINUE: Int = 108
    const val KW_THROW: Int = 109
    const val KW_TRY: Int = 110
    const val KW_CATCH: Int = 111
    const val KW_FINALLY: Int = 112

    // Hard Keywords
    const val KW_PACKAGE: Int = 120
    const val KW_IMPORT: Int = 121
    const val KW_CLASS: Int = 122
    const val KW_INTERFACE: Int = 123
    const val KW_OBJECT: Int = 124
    const val KW_FUN: Int = 125
    const val KW_VAL: Int = 126
    const val KW_VAR: Int = 127
    const val KW_TYPEALIAS: Int = 128
    const val KW_THIS: Int = 129
    const val KW_SUPER: Int = 130
    const val KW_TRUE: Int = 131
    const val KW_FALSE: Int = 132
    const val KW_NULL: Int = 133
    const val KW_IS: Int = 134
    const val KW_IN: Int = 135
    const val KW_AS: Int = 136
    const val KW_TYPEOF: Int = 137

    // Soft / Modifier Keywords
    const val KW_DATA: Int = 150
    const val KW_SEALED: Int = 151
    const val KW_VALUE: Int = 152
    const val KW_INLINE: Int = 153
    const val KW_NOINLINE: Int = 154
    const val KW_CROSSINLINE: Int = 155
    const val KW_REIFIED: Int = 156
    const val KW_COMPANION: Int = 157
    const val KW_INNER: Int = 158
    const val KW_ENUM: Int = 159
    const val KW_ANNOTATION: Int = 160
    const val KW_OPEN: Int = 161
    const val KW_ABSTRACT: Int = 162
    const val KW_FINAL: Int = 163
    const val KW_OVERRIDE: Int = 164
    const val KW_PRIVATE: Int = 165
    const val KW_PROTECTED: Int = 166
    const val KW_INTERNAL: Int = 167
    const val KW_PUBLIC: Int = 168
    const val KW_SUSPEND: Int = 169
    const val KW_TAILREC: Int = 170
    const val KW_OPERATOR: Int = 171
    const val KW_INFIX: Int = 172
    const val KW_EXTERNAL: Int = 173
    const val KW_EXPECT: Int = 174
    const val KW_ACTUAL: Int = 175
    const val KW_CONST: Int = 176
    const val KW_LATEINIT: Int = 177
    const val KW_VARARG: Int = 178
    const val KW_OUT: Int = 179
    const val KW_WHERE: Int = 180
    const val KW_BY: Int = 181
    const val KW_INIT: Int = 182
    const val KW_CONSTRUCTOR: Int = 183
    const val KW_GET: Int = 184
    const val KW_SET: Int = 185
    const val KW_FIELD: Int = 186
    const val KW_CONTEXT: Int = 187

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
        IDENT -> AstTokenCategory.IDENTIFIER
        NUMBER -> AstTokenCategory.NUMBER
        CHAR, STRING_OPEN, STRING_CLOSE, STRING_PART, RAW_STRING_OPEN, RAW_STRING_CLOSE -> AstTokenCategory.STRING
        TEMPLATE_IDENT -> AstTokenCategory.PARAMETER_IDENTIFIER
        TEMPLATE_EXPR_START, TEMPLATE_EXPR_END -> AstTokenCategory.STRING_TEMPLATE_DELIMITER
        COMMENT -> AstTokenCategory.COMMENT
        DOC_COMMENT -> AstTokenCategory.DOC_COMMENT
        SHEBANG -> AstTokenCategory.PREPROCESSOR
        INVALID -> AstTokenCategory.INVALID
        AT -> AstTokenCategory.ANNOTATION
        LPAREN, RPAREN, LBRACE, RBRACE, LBRACKET, RBRACKET, SEMI, COMMA, DOT, COLON, DOUBLE_COLON, ARROW, DOUBLE_ARROW, SAFE_CALL ->
            AstTokenCategory.PUNCTUATION
        in RANGE..PERCENT_ASSIGN, NOT_NULL, ELVIS -> AstTokenCategory.OPERATOR
        in KW_IF..KW_FINALLY -> AstTokenCategory.CONTROL_KEYWORD
        in KW_PACKAGE..KW_TYPEOF -> AstTokenCategory.KEYWORD
        in KW_DATA..KW_CONTEXT -> AstTokenCategory.SOFT_KEYWORD
        EOF -> AstTokenCategory.EOF
        else -> AstTokenCategory.IDENTIFIER
    }
}
