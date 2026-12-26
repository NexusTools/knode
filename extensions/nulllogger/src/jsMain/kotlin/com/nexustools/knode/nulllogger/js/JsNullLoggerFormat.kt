@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.nulllogger.js

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.nulllogger.ColoredText
import com.nexustools.knode.nulllogger.NullLoggerFormat
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

/**
 * Formatting utilities for timestamps, tags, scope chains, and inspected message values.
 */
@JsExport
@JsName("NullLoggerFormat")
class JsNullLoggerFormat(
    tagMode: JsNullLoggerTagMode? = null,
    clock: (() -> Double)? = null
) {
    internal val delegate: NullLoggerFormat = NullLoggerFormat(
        tagMode = (tagMode ?: JsNullLoggerTagMode.fromEnv()).toCommon(),
        clock = if (clock != null) {
            { clock().toLong() }
        } else {
            { KNodeEventLoop.current().hook.currentTimeMillis() }
        }
    )

    val tagMode: JsNullLoggerTagMode
        get() = delegate.tagMode.toJs()

    /**
     * Formats the level tag header for a [JsLoggerLevel] or raw level label string.
     */
    fun formatTag(levelOrLabel: Any): String = when (levelOrLabel) {
        is JsLoggerLevel -> delegate.formatTag(levelOrLabel.toCommon())
        else -> delegate.formatTag(levelOrLabel.toString())
    }

    /**
     * Formats a parsed scope array (`string` or [JsColoredText]) as `*scope1* *scope2*`.
     */
    fun formatScopes(
        scopes: Array<Any>,
        colorize: ((JsColoredText) -> String)? = null
    ): String = delegate.formatScopes(
        scopes = unwrapScopeList(scopes),
        colorize = colorize?.let { fn -> { ct: ColoredText -> fn(ct.toJs()) } }
    )

    /**
     * Formats [messages] into a single body string, inspecting non-string values.
     */
    fun formatMessages(
        messages: Array<Any?>,
        colors: Boolean = false,
        colorize: ((JsColoredText) -> String)? = null
    ): String = delegate.formatMessages(
        messages = unwrapMessageList(messages),
        colors = colors,
        colorize = colorize?.let { fn -> { ct: ColoredText -> fn(ct.toJs()) } }
    )

    /**
     * Formats a complete log line with tag, scopes, messages, and trailing `\n\n`.
     */
    fun formatLine(
        level: JsLoggerLevel,
        scopes: Array<Any>,
        messages: Array<Any?>,
        colors: Boolean = false,
        tagColorize: ((JsLoggerLevel, String) -> String)? = null,
        textColorize: ((JsColoredText) -> String)? = null
    ): String = delegate.formatLine(
        level = level.toCommon(),
        scopes = unwrapScopeList(scopes),
        messages = unwrapMessageList(messages),
        colors = colors,
        tagColorize = tagColorize?.let { fn -> { lvl, tag -> fn(lvl.toJs(), tag) } },
        textColorize = textColorize?.let { fn -> { ct -> fn(ct.toJs()) } }
    )

    companion object {
        @JsStatic
        fun default(): JsNullLoggerFormat = JsNullLoggerFormat()

        @JsStatic
        fun parseScopes(scopes: Array<String>): Array<Any> =
            NullLoggerFormat.parseScopes(scopes.toList()).map { wrapScopeToJs(it) }.toTypedArray()

        @JsStatic
        fun plainScopeName(scope: Any): String =
            NullLoggerFormat.plainScopeName(unwrapSingleValue(scope) ?: "")

        @JsStatic
        fun formatDate(epochMillis: Double): String =
            NullLoggerFormat.formatDate(epochMillis.toLong())
    }
}
