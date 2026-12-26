package com.nexustools.knode.ast.javascript

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Primitive token kind IDs and bitmask flags for the JavaScript/TypeScript Layer 0 lexer.
 */
object JavaScriptTokenKind {
    // Dialect flags (passed via AstParseOptions.dialectFlags)
    const val DIALECT_JSX: Int = 1 shl 0
    const val DIALECT_TYPESCRIPT: Int = 1 shl 1
    const val DIALECT_DTS: Int = 1 shl 2

    // Token flags packed into TokenBuffer.flagsAt(i)
    const val CATEGORY_MASK: Int = 0xFF
    const val FLAG_PRECEDED_BY_NEWLINE: Int = 1 shl 8
    const val FLAG_MULTILINE: Int = 1 shl 9
    const val FLAG_UNTERMINATED: Int = 1 shl 10
    const val FLAG_ESCAPED: Int = 1 shl 11
    const val FLAG_DOC_COMMENT: Int = 1 shl 12
    const val FLAG_PRIVATE_ID: Int = 1 shl 13
    const val FLAG_BIGINT: Int = 1 shl 14
    const val FLAG_REGEX_UNTERMINATED: Int = 1 shl 15
    const val FLAG_INVALID_REGEX_FLAGS: Int = 1 shl 16

    // Identifiers & Literals
    const val IDENT: Int = 1
    const val PRIVATE_IDENT: Int = 2
    const val NUMBER: Int = 3
    const val STRING: Int = 4
    const val TEMPLATE_NO_SUBST: Int = 5
    const val TEMPLATE_HEAD: Int = 6
    const val TEMPLATE_MIDDLE: Int = 7
    const val TEMPLATE_TAIL: Int = 8
    const val TEMPLATE_EXPR_START: Int = 9
    const val TEMPLATE_EXPR_END: Int = 10
    const val REGEX: Int = 11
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
    const val ELLIPSIS: Int = 29
    const val COLON: Int = 30
    const val QUESTION: Int = 31
    const val OPTIONAL_CHAIN: Int = 32
    const val AT: Int = 33

    // Operators
    const val ASSIGN: Int = 40
    const val ARROW: Int = 41
    const val PLUS: Int = 42
    const val MINUS: Int = 43
    const val STAR: Int = 44
    const val STAR_STAR: Int = 45
    const val SLASH: Int = 46
    const val PERCENT: Int = 47
    const val PLUS_PLUS: Int = 48
    const val MINUS_MINUS: Int = 49
    const val EQ: Int = 50
    const val NEQ: Int = 51
    const val STRICT_EQ: Int = 52
    const val STRICT_NEQ: Int = 53
    const val LT: Int = 54
    const val GT: Int = 55
    const val LTE: Int = 56
    const val GTE: Int = 57
    const val SHL: Int = 58
    const val SHR: Int = 59
    const val USHR: Int = 60
    const val AMP: Int = 61
    const val PIPE: Int = 62
    const val CARET: Int = 63
    const val TILDE: Int = 64
    const val BANG: Int = 65
    const val AND_AND: Int = 66
    const val OR_OR: Int = 67
    const val NULLISH: Int = 68
    const val PLUS_ASSIGN: Int = 69
    const val MINUS_ASSIGN: Int = 70
    const val STAR_ASSIGN: Int = 71
    const val STAR_STAR_ASSIGN: Int = 72
    const val SLASH_ASSIGN: Int = 73
    const val PERCENT_ASSIGN: Int = 74
    const val SHL_ASSIGN: Int = 75
    const val SHR_ASSIGN: Int = 76
    const val USHR_ASSIGN: Int = 77
    const val AMP_ASSIGN: Int = 78
    const val PIPE_ASSIGN: Int = 79
    const val CARET_ASSIGN: Int = 80
    const val AND_AND_ASSIGN: Int = 81
    const val OR_OR_ASSIGN: Int = 82
    const val NULLISH_ASSIGN: Int = 83

    // JS Control Keywords
    const val KW_IF: Int = 100
    const val KW_ELSE: Int = 101
    const val KW_FOR: Int = 102
    const val KW_WHILE: Int = 103
    const val KW_DO: Int = 104
    const val KW_SWITCH: Int = 105
    const val KW_CASE: Int = 106
    const val KW_DEFAULT: Int = 107
    const val KW_BREAK: Int = 108
    const val KW_CONTINUE: Int = 109
    const val KW_RETURN: Int = 110
    const val KW_THROW: Int = 111
    const val KW_TRY: Int = 112
    const val KW_CATCH: Int = 113
    const val KW_FINALLY: Int = 114
    const val KW_YIELD: Int = 115
    const val KW_AWAIT: Int = 116

    // JS Keywords
    const val KW_FUNCTION: Int = 120
    const val KW_CLASS: Int = 121
    const val KW_EXTENDS: Int = 122
    const val KW_CONST: Int = 123
    const val KW_LET: Int = 124
    const val KW_VAR: Int = 125
    const val KW_IMPORT: Int = 126
    const val KW_EXPORT: Int = 127
    const val KW_NEW: Int = 128
    const val KW_THIS: Int = 129
    const val KW_SUPER: Int = 130
    const val KW_TYPEOF: Int = 131
    const val KW_INSTANCEOF: Int = 132
    const val KW_IN: Int = 133
    const val KW_DELETE: Int = 134
    const val KW_VOID: Int = 135
    const val KW_DEBUGGER: Int = 136
    const val KW_WITH: Int = 137
    const val KW_ENUM: Int = 138
    const val KW_TRUE: Int = 139
    const val KW_FALSE: Int = 140
    const val KW_NULL: Int = 141
    const val KW_ASYNC: Int = 142
    const val KW_STATIC: Int = 143
    const val KW_FROM: Int = 144
    const val KW_AS: Int = 145
    const val KW_OF: Int = 146
    const val KW_GET: Int = 147
    const val KW_SET: Int = 148
    const val KW_ACCESSOR: Int = 149
    const val KW_USING: Int = 150

    // TypeScript Keywords (classified when DIALECT_TYPESCRIPT is set)
    const val KW_TYPE: Int = 160
    const val KW_INTERFACE: Int = 161
    const val KW_NAMESPACE: Int = 162
    const val KW_MODULE: Int = 163
    const val KW_DECLARE: Int = 164
    const val KW_IMPLEMENTS: Int = 165
    const val KW_READONLY: Int = 166
    const val KW_ABSTRACT: Int = 167
    const val KW_OVERRIDE: Int = 168
    const val KW_PUBLIC: Int = 169
    const val KW_PRIVATE: Int = 170
    const val KW_PROTECTED: Int = 171
    const val KW_SATISFIES: Int = 172
    const val KW_KEYOF: Int = 173
    const val KW_INFER: Int = 174
    const val KW_IS: Int = 175
    const val KW_ASSERTS: Int = 176
    const val KW_UNIQUE: Int = 177
    const val KW_OUT: Int = 178
    const val KW_ANY: Int = 179
    const val KW_UNKNOWN: Int = 180
    const val KW_NEVER: Int = 181
    const val KW_GLOBAL: Int = 182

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
        PRIVATE_IDENT -> AstTokenCategory.PROPERTY_IDENTIFIER
        NUMBER -> AstTokenCategory.NUMBER
        STRING, TEMPLATE_NO_SUBST, TEMPLATE_HEAD, TEMPLATE_MIDDLE, TEMPLATE_TAIL -> AstTokenCategory.STRING
        TEMPLATE_EXPR_START, TEMPLATE_EXPR_END -> AstTokenCategory.STRING_TEMPLATE_DELIMITER
        REGEX -> AstTokenCategory.REGEX
        COMMENT -> AstTokenCategory.COMMENT
        DOC_COMMENT -> AstTokenCategory.DOC_COMMENT
        SHEBANG -> AstTokenCategory.PREPROCESSOR
        INVALID -> AstTokenCategory.INVALID
        AT -> AstTokenCategory.ANNOTATION
        LPAREN, RPAREN, LBRACE, RBRACE, LBRACKET, RBRACKET, SEMI, COMMA, DOT, ELLIPSIS, COLON, OPTIONAL_CHAIN ->
            AstTokenCategory.PUNCTUATION
        in ASSIGN..NULLISH_ASSIGN, QUESTION -> AstTokenCategory.OPERATOR
        in KW_IF..KW_AWAIT -> AstTokenCategory.CONTROL_KEYWORD
        in KW_FUNCTION..KW_NULL -> AstTokenCategory.KEYWORD
        in KW_ASYNC..KW_USING -> AstTokenCategory.SOFT_KEYWORD
        in KW_TYPE..KW_GLOBAL -> AstTokenCategory.KEYWORD
        EOF -> AstTokenCategory.EOF
        else -> AstTokenCategory.IDENTIFIER
    }

    fun isContextualKeyword(kind: Int): Boolean = when (kind) {
        KW_AS, KW_TYPE, KW_FROM, KW_OF, KW_IMPLEMENTS, KW_INTERFACE, KW_ENUM,
        KW_PUBLIC, KW_PRIVATE, KW_PROTECTED, KW_READONLY, KW_STATIC, KW_ABSTRACT,
        KW_ASYNC, KW_GET, KW_SET, KW_ACCESSOR, KW_USING, KW_OVERRIDE, KW_DECLARE,
        KW_NAMESPACE, KW_MODULE, KW_SATISFIES, KW_OUT, KW_INFER, KW_KEYOF, KW_IS,
        KW_ASSERTS, KW_ANY, KW_UNKNOWN, KW_NEVER, KW_UNIQUE, KW_GLOBAL -> true
        else -> false
    }

    fun isIdentifierLike(kind: Int): Boolean =
        kind == IDENT || isContextualKeyword(kind)
}
