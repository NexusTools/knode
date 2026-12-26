@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.htmlparser.HtmlEntityDecoder
import kotlin.js.JsStatic

/**
 * Full WHATWG HTML5 & XML character reference decoder and HTML/XML text/attribute escaper.
 */
@JsExport
@JsName("HtmlEntityDecoder")
class JsHtmlEntityDecoder private constructor() {
    companion object {
        /**
         * Decodes HTML5 character references in [input].
         */
        @JsStatic
        fun decodeHtml(input: String, inAttribute: Boolean = false): String =
            HtmlEntityDecoder.decodeHtml(input, inAttribute)

        /**
         * Decodes XML predefined and semicolon-terminated numeric character references in [input].
         */
        @JsStatic
        fun decodeXml(input: String): String =
            HtmlEntityDecoder.decodeXml(input)

        /**
         * Decodes character references in [input] using HTML5 ([xmlMode] = `false`) or XML ([xmlMode] = `true`) rules.
         */
        @JsStatic
        fun decode(input: String, xmlMode: Boolean = false, inAttribute: Boolean = false): String =
            HtmlEntityDecoder.decode(input, xmlMode, inAttribute)

        /**
         * Resolves a single named character reference (with or without trailing `;`).
         */
        @JsStatic
        fun decodeNamedEntity(name: String, xmlMode: Boolean = false): String? =
            HtmlEntityDecoder.decodeNamedEntity(name, xmlMode)

        /**
         * Converts a numeric Unicode [codePoint] to a UTF-16 string.
         */
        @JsStatic
        fun decodeCodePoint(codePoint: Int, applyHtmlC1Remap: Boolean = true): String =
            HtmlEntityDecoder.decodeCodePoint(codePoint, applyHtmlC1Remap)

        /**
         * Escapes `&`, `<`, and `>` in plain text for safe HTML/XML serialization.
         */
        @JsStatic
        fun escapeText(text: String): String =
            HtmlEntityDecoder.escapeText(text)

        /**
         * Escapes `&` and `"` inside double-quoted attribute values.
         */
        @JsStatic
        fun escapeAttribute(value: String): String =
            HtmlEntityDecoder.escapeAttribute(value)
    }
}
