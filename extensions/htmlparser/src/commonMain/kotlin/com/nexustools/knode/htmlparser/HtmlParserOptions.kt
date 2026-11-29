package com.nexustools.knode.htmlparser

/**
 * Configuration options controlling tokenization, parsing, and DOM tree construction
 * in [HtmlTokenizer], [HtmlParser], [HtmlParserStream], and [DomHandler].
 *
 * Defaults match `htmlparser2`: HTML mode (`xmlMode = false`), entity decoding enabled,
 * tag and attribute names lowercased unless [xmlMode] is enabled, and start/end indices
 * disabled on DOM nodes until requested.
 */
data class HtmlParserOptions(
    val xmlMode: Boolean = false,
    val decodeEntities: Boolean = true,
    val lowerCaseTags: Boolean = !xmlMode,
    val lowerCaseAttributeNames: Boolean = !xmlMode,
    val recognizeSelfClosing: Boolean = xmlMode,
    val recognizeCDATA: Boolean = xmlMode,
    val withStartIndices: Boolean = false,
    val withEndIndices: Boolean = false
)
