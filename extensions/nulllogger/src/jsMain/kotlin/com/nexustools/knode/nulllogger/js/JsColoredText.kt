@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.nulllogger.js

import com.nexustools.knode.nulllogger.ColoredText
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

/**
 * Text segment paired with a normalized color specification (named ANSI color,
 * single-letter alias, hex `x`/`0x` xterm-256 index, or numeric index `0..255`).
 */
@JsExport
@JsName("ColoredText")
class JsColoredText(text: String, color: Any) {
    internal val delegate: ColoredText = when (color) {
        is Int -> ColoredText(text, color)
        is Number -> ColoredText(text, color.toInt())
        else -> ColoredText(text, color.toString())
    }

    val text: String
        get() = delegate.text

    val color: Any
        get() = delegate.color

    override fun toString(): String = delegate.toString()

    override fun equals(other: Any?): Boolean =
        other is JsColoredText && delegate == other.delegate

    override fun hashCode(): Int = delegate.hashCode()
}
