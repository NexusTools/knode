package com.nexustools.knode.ast.css

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Primitive token kind constants and metadata helpers for the CSS Level 4 / SCSS / GenericUI lexer.
 */
object CssTokenKind {
    const val EOF: Int = 0
    const val INVALID: Int = 1

    const val IDENTIFIER: Int = 2
    const val AT_KEYWORD: Int = 3          // @media, @windows, @backend, @mixin, etc.
    const val GENERICUI_AT_KEYWORD: Int = 4 // @windows, @macos, @ios, @ipados, @android, @gtk, @kde, @swing, @curses, @web, @backend
    const val SCSS_VAR: Int = 5            // $primary-color
    const val CUSTOM_PROP: Int = 6         // --surface-bg
    const val HASH_COLOR: Int = 7          // #fff, #11223344 (valid 3/4/6/8 hex color)
    const val HASH_ID: Int = 8             // #header (selector ID)
    const val DIMENSION: Int = 9           // 16px, 1.5rem, 100%, 45deg, 200ms
    const val NUMBER: Int = 10             // 42, 0.5
    const val STRING: Int = 11             // "...", '...'
    const val URL_LITERAL: Int = 12        // url(...)
    const val LINE_COMMENT: Int = 13       // // ...
    const val BLOCK_COMMENT: Int = 14      // /* ... */
    const val FUNCTION_NAME: Int = 15      // calc(, var(, color-mix(, rgb(
    const val INTERP_START: Int = 16       // #{
    const val INTERP_END: Int = 17         // }

    // Selectors, Operators & Punctuation
    const val AMP: Int = 30                // &
    const val STAR: Int = 31               // *
    const val PLUS: Int = 32               // +
    const val MINUS: Int = 33              // -
    const val SLASH: Int = 34              // /
    const val PERCENT: Int = 35            // %
    const val GT: Int = 36                 // >
    const val TILDE: Int = 37              // ~
    const val DOT: Int = 38                // .
    const val COLON: Int = 39              // :
    const val DOUBLE_COLON: Int = 40       // ::
    const val SEMI: Int = 41               // ;
    const val COMMA: Int = 42              // ,
    const val BANG: Int = 43               // !
    const val EQUALS: Int = 44             // =
    const val ATTR_MATCH_OP: Int = 45      // ~=, |=, ^=, $=, *=
    const val LPAREN: Int = 46             // (
    const val RPAREN: Int = 47             // )
    const val LBRACK: Int = 48             // [
    const val RBRACK: Int = 49             // ]
    const val LBRACE: Int = 50             // {
    const val RBRACE: Int = 51             // }

    const val FLAG_NONE: Int = 0
    const val FLAG_PRECEDED_BY_SPACE: Int = 1 shl 0
    const val FLAG_MULTILINE: Int = 1 shl 1
    const val FLAG_UNTERMINATED: Int = 1 shl 2

    val GENERICUI_BACKEND_DIRECTIVES: Set<String> = setOf(
        "windows",
        "macos",
        "ios",
        "ipados",
        "android",
        "gtk",
        "kde",
        "swing",
        "curses",
        "web",
        "backend"
    )

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        EOF -> AstTokenCategory.EOF
        INVALID -> AstTokenCategory.INVALID
        IDENTIFIER -> AstTokenCategory.IDENTIFIER
        AT_KEYWORD, GENERICUI_AT_KEYWORD -> AstTokenCategory.ANNOTATION
        SCSS_VAR, CUSTOM_PROP -> AstTokenCategory.PROPERTY_IDENTIFIER
        HASH_COLOR -> AstTokenCategory.CSS_COLOR
        HASH_ID, AMP -> AstTokenCategory.SELECTOR
        DIMENSION -> AstTokenCategory.CSS_UNIT
        NUMBER -> AstTokenCategory.NUMBER
        STRING, URL_LITERAL -> AstTokenCategory.STRING
        INTERP_START, INTERP_END -> AstTokenCategory.STRING_TEMPLATE_DELIMITER
        LINE_COMMENT, BLOCK_COMMENT -> AstTokenCategory.COMMENT
        FUNCTION_NAME -> AstTokenCategory.FUNCTION_IDENTIFIER
        in STAR..ATTR_MATCH_OP -> AstTokenCategory.OPERATOR
        in LPAREN..RBRACE -> AstTokenCategory.PUNCTUATION
        else -> AstTokenCategory.INVALID
    }
}
