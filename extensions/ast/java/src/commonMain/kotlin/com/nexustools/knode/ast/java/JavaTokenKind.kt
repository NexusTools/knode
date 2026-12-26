package com.nexustools.knode.ast.java

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Primitive token kind IDs and bitmask flags for Java 25.
 */
object JavaTokenKind {
    const val CATEGORY_MASK: Int = 0xFF
    const val FLAG_PRECEDED_BY_NEWLINE: Int = 1 shl 8
    const val FLAG_MULTILINE: Int = 1 shl 9
    const val FLAG_UNTERMINATED: Int = 1 shl 10
    const val FLAG_ESCAPED: Int = 1 shl 11
    const val FLAG_DOC_COMMENT: Int = 1 shl 12
    const val FLAG_TEXT_BLOCK: Int = 1 shl 13

    const val IDENT: Int = 1
    const val NUMBER: Int = 2
    const val CHAR: Int = 3
    const val STRING: Int = 4
    const val TEXT_BLOCK: Int = 5
    const val COMMENT: Int = 6
    const val DOC_COMMENT: Int = 7
    const val INVALID: Int = 8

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
    const val DOUBLE_COLON: Int = 31
    const val AT: Int = 32
    const val ARROW: Int = 33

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
    const val LT: Int = 50
    const val GT: Int = 51
    const val LTE: Int = 52
    const val GTE: Int = 53
    const val SHL: Int = 54
    const val SHR: Int = 55
    const val USHR: Int = 56
    const val AMP: Int = 57
    const val PIPE: Int = 58
    const val CARET: Int = 59
    const val TILDE: Int = 60
    const val BANG: Int = 61
    const val QUESTION: Int = 62
    const val AND_AND: Int = 63
    const val OR_OR: Int = 64
    const val PLUS_ASSIGN: Int = 65
    const val MINUS_ASSIGN: Int = 66
    const val STAR_ASSIGN: Int = 67
    const val SLASH_ASSIGN: Int = 68
    const val PERCENT_ASSIGN: Int = 69
    const val AMP_ASSIGN: Int = 70
    const val PIPE_ASSIGN: Int = 71
    const val CARET_ASSIGN: Int = 72
    const val SHL_ASSIGN: Int = 73
    const val SHR_ASSIGN: Int = 74
    const val USHR_ASSIGN: Int = 75

    // Control Keywords
    const val KW_IF: Int = 100
    const val KW_ELSE: Int = 101
    const val KW_SWITCH: Int = 102
    const val KW_CASE: Int = 103
    const val KW_DEFAULT: Int = 104
    const val KW_FOR: Int = 105
    const val KW_WHILE: Int = 106
    const val KW_DO: Int = 107
    const val KW_BREAK: Int = 108
    const val KW_CONTINUE: Int = 109
    const val KW_RETURN: Int = 110
    const val KW_THROW: Int = 111
    const val KW_TRY: Int = 112
    const val KW_CATCH: Int = 113
    const val KW_FINALLY: Int = 114
    const val KW_YIELD: Int = 115
    const val KW_WHEN: Int = 116
    const val KW_ASSERT: Int = 117

    // Declaration & Type Keywords
    const val KW_PACKAGE: Int = 120
    const val KW_IMPORT: Int = 121
    const val KW_CLASS: Int = 122
    const val KW_INTERFACE: Int = 123
    const val KW_ENUM: Int = 124
    const val KW_RECORD: Int = 125
    const val KW_EXTENDS: Int = 126
    const val KW_IMPLEMENTS: Int = 127
    const val KW_PERMITS: Int = 128
    const val KW_SEALED: Int = 129
    const val KW_NON_SEALED: Int = 130
    const val KW_PUBLIC: Int = 131
    const val KW_PROTECTED: Int = 132
    const val KW_PRIVATE: Int = 133
    const val KW_STATIC: Int = 134
    const val KW_FINAL: Int = 135
    const val KW_ABSTRACT: Int = 136
    const val KW_NATIVE: Int = 137
    const val KW_SYNCHRONIZED: Int = 138
    const val KW_VOLATILE: Int = 139
    const val KW_TRANSIENT: Int = 140
    const val KW_STRICTFP: Int = 141
    const val KW_THROWS: Int = 142
    const val KW_NEW: Int = 143
    const val KW_THIS: Int = 144
    const val KW_SUPER: Int = 145
    const val KW_INSTANCEOF: Int = 146
    const val KW_VOID: Int = 147
    const val KW_BOOLEAN: Int = 148
    const val KW_BYTE: Int = 149
    const val KW_SHORT: Int = 150
    const val KW_INT: Int = 151
    const val KW_LONG: Int = 152
    const val KW_CHAR: Int = 153
    const val KW_FLOAT: Int = 154
    const val KW_DOUBLE: Int = 155
    const val KW_VAR: Int = 156
    const val KW_TRUE: Int = 157
    const val KW_FALSE: Int = 158
    const val KW_NULL: Int = 159

    // Java Module Keywords
    const val KW_MODULE: Int = 170
    const val KW_OPEN: Int = 171
    const val KW_REQUIRES: Int = 172
    const val KW_TRANSITIVE: Int = 173
    const val KW_EXPORTS: Int = 174
    const val KW_OPENS: Int = 175
    const val KW_TO: Int = 176
    const val KW_USES: Int = 177
    const val KW_PROVIDES: Int = 178
    const val KW_WITH: Int = 179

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
        NUMBER -> AstTokenCategory.NUMBER
        CHAR, STRING, TEXT_BLOCK -> AstTokenCategory.STRING
        COMMENT -> AstTokenCategory.COMMENT
        DOC_COMMENT -> AstTokenCategory.DOC_COMMENT
        INVALID -> AstTokenCategory.INVALID
        AT -> AstTokenCategory.ANNOTATION
        LPAREN, RPAREN, LBRACE, RBRACE, LBRACKET, RBRACKET, SEMI, COMMA, DOT, ELLIPSIS, COLON, DOUBLE_COLON, ARROW ->
            AstTokenCategory.PUNCTUATION
        in ASSIGN..USHR_ASSIGN -> AstTokenCategory.OPERATOR
        in KW_IF..KW_ASSERT -> AstTokenCategory.CONTROL_KEYWORD
        in KW_PACKAGE..KW_NULL -> AstTokenCategory.KEYWORD
        in KW_MODULE..KW_WITH -> AstTokenCategory.SOFT_KEYWORD
        EOF -> AstTokenCategory.EOF
        else -> AstTokenCategory.IDENTIFIER
    }
}
