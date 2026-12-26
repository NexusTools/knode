@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.htmlparser.HtmlParserOptions

/**
 * Configuration options controlling tokenization, parsing, and DOM tree construction.
 */
@JsExport
@JsName("HtmlParserOptions")
class JsHtmlParserOptions(
    val xmlMode: Boolean = false,
    val decodeEntities: Boolean = true,
    val lowerCaseTags: Boolean = !xmlMode,
    val lowerCaseAttributeNames: Boolean = !xmlMode,
    val recognizeSelfClosing: Boolean = xmlMode,
    val recognizeCDATA: Boolean = xmlMode,
    val withStartIndices: Boolean = false,
    val withEndIndices: Boolean = false
) {
    @JsExport.Ignore
    fun toCommon(): HtmlParserOptions = HtmlParserOptions(
        xmlMode = xmlMode,
        decodeEntities = decodeEntities,
        lowerCaseTags = lowerCaseTags,
        lowerCaseAttributeNames = lowerCaseAttributeNames,
        recognizeSelfClosing = recognizeSelfClosing,
        recognizeCDATA = recognizeCDATA,
        withStartIndices = withStartIndices,
        withEndIndices = withEndIndices
    )
}

internal fun toJsHtmlParserOptions(options: dynamic): JsHtmlParserOptions {
    if (options == null || options === undefined) {
        return JsHtmlParserOptions()
    }
    if (options is JsHtmlParserOptions) {
        return options as JsHtmlParserOptions
    }
    val xmlMode = readOptionBoolean(options, "xmlMode", defaultValue = false)
    return JsHtmlParserOptions(
        xmlMode = xmlMode,
        decodeEntities = readOptionBoolean(options, "decodeEntities", defaultValue = true),
        lowerCaseTags = readOptionBoolean(options, "lowerCaseTags", defaultValue = !xmlMode),
        lowerCaseAttributeNames = readOptionBoolean(options, "lowerCaseAttributeNames", defaultValue = !xmlMode),
        recognizeSelfClosing = readOptionBoolean(options, "recognizeSelfClosing", defaultValue = xmlMode),
        recognizeCDATA = readOptionBoolean(options, "recognizeCDATA", defaultValue = xmlMode),
        withStartIndices = readOptionBoolean(options, "withStartIndices", defaultValue = false),
        withEndIndices = readOptionBoolean(options, "withEndIndices", defaultValue = false)
    )
}

internal fun toHtmlParserOptions(options: dynamic): HtmlParserOptions =
    toJsHtmlParserOptions(options).toCommon()

private fun readOptionBoolean(obj: dynamic, key: String, defaultValue: Boolean): Boolean {
    val raw: dynamic = obj[key]
    if (raw == null || raw === undefined) return defaultValue
    return js("Boolean(raw)") as Boolean
}
