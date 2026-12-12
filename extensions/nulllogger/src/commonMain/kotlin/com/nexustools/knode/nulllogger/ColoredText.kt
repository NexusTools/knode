package com.nexustools.knode.nulllogger

/**
 * Text segment paired with a normalized npm `nulllogger` color specification (named ANSI color,
 * single-letter alias, hex `x`/`0x` xterm-256 index, or numeric index).
 */
class ColoredText private constructor(
    val text: String,
    val color: Any
) {
    constructor(text: String, color: String) : this(text, normalizeStringColor(color))

    constructor(text: String, color: Int) : this(text, color as Any)

    internal fun withText(newText: String): ColoredText = ColoredText(newText, color)

    internal fun toAnsiWrapped(content: String = text): String {
        val prefix = when (val c = color) {
            is String -> NAMED_ANSI[c] ?: return content
            is Int -> if (c in 0..255) "\u001B[38;5;${c}m" else return content
            else -> return content
        }
        return "$prefix$content\u001B[39m"
    }

    internal fun toCssColor(): String? = when (val c = color) {
        is String -> NAMED_CSS[c]
        is Int -> xtermToCss(c)
        else -> null
    }

    override fun toString(): String = text

    override fun equals(other: Any?): Boolean =
        other is ColoredText && text == other.text && color == other.color

    override fun hashCode(): Int = 31 * text.hashCode() + color.hashCode()

    companion object {
        private val DECIMAL_REGEX = Regex("^\\d+$")
        private val HEX_REGEX = Regex("^0?x([a-fA-F0-9]+)$")

        private val COLOR_MAPPINGS: Map<String, String> = mapOf(
            "e" to "black",
            "E" to "black",
            "Black" to "black",
            "BLACK" to "black",
            "r" to "red",
            "R" to "red",
            "Red" to "red",
            "RED" to "red",
            "g" to "green",
            "G" to "green",
            "Green" to "green",
            "GREEN" to "green",
            "y" to "yellow",
            "Y" to "yellow",
            "Yellow" to "yellow",
            "YELLOW" to "yellow",
            "b" to "blue",
            "B" to "blue",
            "Blue" to "blue",
            "BLUE" to "blue",
            "m" to "magenta",
            "M" to "magenta",
            "Magenta" to "magenta",
            "MAGENTA" to "magenta",
            "c" to "cyan",
            "C" to "cyan",
            "Cyan" to "cyan",
            "CYAN" to "cyan",
            "w" to "white",
            "W" to "white",
            "White" to "white",
            "WHITE" to "white",
            "grey" to "blackBright",
            "gray" to "blackBright",
            "GREY" to "blackBright",
            "GRAY" to "blackBright"
        )

        private val BASIC_NAMES = arrayOf(
            "black", "red", "green", "yellow", "blue", "magenta", "cyan", "white"
        )

        private val NAMED_ANSI: Map<String, String> = mapOf(
            "black" to "\u001B[30m",
            "red" to "\u001B[31m",
            "green" to "\u001B[32m",
            "yellow" to "\u001B[33m",
            "blue" to "\u001B[34m",
            "magenta" to "\u001B[35m",
            "cyan" to "\u001B[36m",
            "white" to "\u001B[37m",
            "blackBright" to "\u001B[90m",
            "redBright" to "\u001B[91m",
            "greenBright" to "\u001B[92m",
            "yellowBright" to "\u001B[93m",
            "blueBright" to "\u001B[94m",
            "magentaBright" to "\u001B[95m",
            "cyanBright" to "\u001B[96m",
            "whiteBright" to "\u001B[97m"
        )

        private val NAMED_CSS: Map<String, String> = mapOf(
            "black" to "#000000",
            "red" to "#cd3131",
            "green" to "#0dbc79",
            "yellow" to "#e5e510",
            "blue" to "#2472c8",
            "magenta" to "#bc3fbc",
            "cyan" to "#11a8cd",
            "white" to "#e5e5e5",
            "blackBright" to "#666666",
            "redBright" to "#f14c4c",
            "greenBright" to "#23d18b",
            "yellowBright" to "#f5f543",
            "blueBright" to "#3b8eea",
            "magentaBright" to "#d670d6",
            "cyanBright" to "#29b8db",
            "whiteBright" to "#ffffff"
        )

        private fun normalizeStringColor(raw: String): Any {
            val hexMatch = HEX_REGEX.matchEntire(raw)
            if (hexMatch != null) {
                return hexMatch.groupValues[1].toInt(16)
            }
            if (DECIMAL_REGEX.matches(raw)) {
                val idx = raw.toIntOrNull()
                if (idx != null) {
                    return if (idx in 0..7) BASIC_NAMES[idx] else idx
                }
            }
            return COLOR_MAPPINGS[raw] ?: raw
        }

        private fun xtermToCss(code: Int): String? {
            if (code !in 0..255) return null
            if (code < 8) return NAMED_CSS[BASIC_NAMES[code]]
            if (code < 16) {
                val bright = arrayOf(
                    "#666666", "#f14c4c", "#23d18b", "#f5f543",
                    "#3b8eea", "#d670d6", "#29b8db", "#ffffff"
                )
                return bright[code - 8]
            }
            if (code < 232) {
                val n = code - 16
                val r = cubeComponent(n / 36)
                val g = cubeComponent((n / 6) % 6)
                val b = cubeComponent(n % 6)
                return "#${hex2(r)}${hex2(g)}${hex2(b)}"
            }
            val gray = 8 + (code - 232) * 10
            val gHex = hex2(gray)
            return "#$gHex$gHex$gHex"
        }

        private fun cubeComponent(v: Int): Int = if (v == 0) 0 else 55 + v * 40

        private fun hex2(v: Int): String {
            val digits = "0123456789abcdef"
            return "${digits[(v ushr 4) and 0xF]}${digits[v and 0xF]}"
        }
    }
}
