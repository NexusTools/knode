package com.nexustools.knode.ast.shell

import com.nexustools.knode.ast.model.AstTokenCategory

internal object ShellTokenKind {
    const val KEYWORD: Int = 1
    const val CONTROL_KEYWORD: Int = 2
    const val WORD: Int = 3
    const val VARIABLE: Int = 4
    const val PARAM_EXPANSION: Int = 5
    const val CMD_SUBST_START: Int = 6
    const val BACKTICK_SUBST: Int = 7
    const val STRING_DOUBLE: Int = 8
    const val STRING_SINGLE: Int = 9
    const val HEREDOC_OP: Int = 10
    const val HEREDOC_BODY: Int = 11
    const val HEREDOC_END: Int = 12
    const val PIPE: Int = 13
    const val AND_IF: Int = 14
    const val OR_IF: Int = 15
    const val SEMI: Int = 16
    const val DOUBLE_SEMI: Int = 17
    const val AMP: Int = 18
    const val REDIRECT: Int = 19
    const val LPAREN: Int = 20
    const val RPAREN: Int = 21
    const val LBRACE: Int = 22
    const val RBRACE: Int = 23
    const val LBRACKET: Int = 24
    const val RBRACKET: Int = 25
    const val DOUBLE_LBRACKET: Int = 26
    const val DOUBLE_RBRACKET: Int = 27
    const val ASSIGNMENT_WORD: Int = 28
    const val NUMBER: Int = 29
    const val COMMENT: Int = 30
    const val NEWLINE: Int = 31
    const val INVALID: Int = 32
    const val EOF: Int = 33

    const val FLAG_UNTERMINATED: Int = 1 shl 0
    const val FLAG_HEREDOC_STRIP_TABS: Int = 1 shl 1
    const val FLAG_HEREDOC_QUOTED: Int = 1 shl 2
    const val FLAG_BLOCK_COMMENT: Int = 1 shl 3
    const val FLAG_PS_ENV_VAR: Int = 1 shl 4

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        KEYWORD -> AstTokenCategory.KEYWORD
        CONTROL_KEYWORD -> AstTokenCategory.CONTROL_KEYWORD
        WORD -> AstTokenCategory.IDENTIFIER
        VARIABLE, PARAM_EXPANSION -> AstTokenCategory.PARAMETER_IDENTIFIER
        CMD_SUBST_START, BACKTICK_SUBST -> AstTokenCategory.STRING_TEMPLATE_DELIMITER
        STRING_DOUBLE, STRING_SINGLE, HEREDOC_BODY -> AstTokenCategory.STRING
        HEREDOC_OP, HEREDOC_END -> AstTokenCategory.STRING_TEMPLATE_DELIMITER
        PIPE, AND_IF, OR_IF, REDIRECT, AMP -> AstTokenCategory.OPERATOR
        SEMI, DOUBLE_SEMI, LPAREN, RPAREN, LBRACE, RBRACE,
        LBRACKET, RBRACKET, DOUBLE_LBRACKET, DOUBLE_RBRACKET -> AstTokenCategory.PUNCTUATION
        ASSIGNMENT_WORD -> AstTokenCategory.PROPERTY_IDENTIFIER
        NUMBER -> AstTokenCategory.NUMBER
        COMMENT -> AstTokenCategory.COMMENT
        NEWLINE -> AstTokenCategory.NEWLINE
        EOF -> AstTokenCategory.EOF
        else -> AstTokenCategory.INVALID
    }
}
