package com.nexustools.knode.ast.html

import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Primitive token kind constants and metadata helpers for the HTML5 / XML / SVG lexer.
 */
object HtmlTokenKind {
    const val EOF: Int = 0
    const val INVALID: Int = 1

    const val TAG_OPEN: Int = 2        // <
    const val TAG_CLOSE_OPEN: Int = 3  // </
    const val TAG_CLOSE: Int = 4       // >
    const val TAG_SELF_CLOSE: Int = 5  // />
    const val TAG_NAME: Int = 6
    const val ATTR_NAME: Int = 7
    const val EQUALS: Int = 8          // =
    const val ATTR_VALUE: Int = 9      // "...", '...', or unquoted
    const val TEXT: Int = 10
    const val RAW_TEXT: Int = 11       // <script>/<style>/<textarea>/<title> body
    const val ENTITY_REF: Int = 12     // &amp;, &#123;, &#x1F;
    const val COMMENT: Int = 13        // <!-- ... -->
    const val CDATA: Int = 14          // <![CDATA[ ... ]]>
    const val DOCTYPE: Int = 15        // <!DOCTYPE ...>
    const val PI: Int = 16             // <?xml ...?>

    const val FLAG_NONE: Int = 0
    const val FLAG_MULTILINE: Int = 1 shl 1
    const val FLAG_UNTERMINATED: Int = 1 shl 2
    const val FLAG_QUOTED_DOUBLE: Int = 1 shl 3
    const val FLAG_QUOTED_SINGLE: Int = 1 shl 4
    const val FLAG_UNQUOTED: Int = 1 shl 5

    fun categoryOf(kind: Int): AstTokenCategory = when (kind) {
        EOF -> AstTokenCategory.EOF
        INVALID -> AstTokenCategory.INVALID
        TAG_OPEN, TAG_CLOSE_OPEN, TAG_CLOSE, TAG_SELF_CLOSE, EQUALS -> AstTokenCategory.PUNCTUATION
        TAG_NAME -> AstTokenCategory.TAG
        ATTR_NAME -> AstTokenCategory.ATTRIBUTE_NAME
        ATTR_VALUE -> AstTokenCategory.STRING
        TEXT, RAW_TEXT -> AstTokenCategory.IDENTIFIER
        ENTITY_REF -> AstTokenCategory.STRING_ESCAPE
        COMMENT -> AstTokenCategory.COMMENT
        CDATA, DOCTYPE, PI -> AstTokenCategory.PREPROCESSOR
        else -> AstTokenCategory.INVALID
    }
}
