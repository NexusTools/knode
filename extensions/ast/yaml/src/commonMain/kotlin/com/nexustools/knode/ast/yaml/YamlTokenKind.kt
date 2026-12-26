package com.nexustools.knode.ast.yaml

import com.nexustools.knode.ast.model.AstTokenCategory

internal object YamlTokenKind {
    const val DOC_START: Int = 1
    const val DOC_END: Int = 2
    const val DIRECTIVE: Int = 3
    const val COLON: Int = 4
    const val DASH: Int = 5
    const val QUESTION: Int = 6
    const val COMMA: Int = 7
    const val LBRACE: Int = 8
    const val RBRACE: Int = 9
    const val LBRACKET: Int = 10
    const val RBRACKET: Int = 11
    const val ANCHOR: Int = 12
    const val ALIAS: Int = 13
    const val TAG: Int = 14
    const val MERGE_KEY: Int = 15
    const val BLOCK_SCALAR_HEADER: Int = 16
    const val BLOCK_SCALAR_TEXT: Int = 17
    const val STRING_DOUBLE: Int = 18
    const val STRING_SINGLE: Int = 19
    const val SCALAR: Int = 20
    const val NUMBER: Int = 21
    const val BOOLEAN: Int = 22
    const val NULL: Int = 23
    const val COMMENT: Int = 24
    const val INVALID: Int = 25
    const val EOF: Int = 26

    const val FLAG_UNTERMINATED: Int = 1 shl 0
    const val FLAG_TAB_INDENT: Int = 1 shl 1
    const val FLAG_FOLDED: Int = 1 shl 2
    const val FLAG_CHOMP_STRIP: Int = 1 shl 3
    const val FLAG_CHOMP_KEEP: Int = 1 shl 4
    const val FLAG_ESCAPED: Int = 1 shl 5
    const val EXPLICIT_INDENT_SHIFT: Int = 8

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        DOC_START, DOC_END, DIRECTIVE -> AstTokenCategory.PREPROCESSOR
        COLON, DASH, QUESTION, COMMA, LBRACE, RBRACE, LBRACKET, RBRACKET -> AstTokenCategory.PUNCTUATION
        ANCHOR, ALIAS -> AstTokenCategory.ANNOTATION
        TAG -> AstTokenCategory.TYPE_IDENTIFIER
        MERGE_KEY -> AstTokenCategory.OPERATOR
        BLOCK_SCALAR_HEADER -> AstTokenCategory.STRING_TEMPLATE_DELIMITER
        BLOCK_SCALAR_TEXT, STRING_DOUBLE, STRING_SINGLE, SCALAR -> AstTokenCategory.STRING
        NUMBER -> AstTokenCategory.NUMBER
        BOOLEAN, NULL -> AstTokenCategory.KEYWORD
        COMMENT -> AstTokenCategory.COMMENT
        EOF -> AstTokenCategory.EOF
        else -> AstTokenCategory.INVALID
    }
}
