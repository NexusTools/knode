package com.nexustools.knode.schema

/**
 * Pure-Kotlin hex and CSS color parser/formatter (`#RGB`, `#RGBA`, `#RRGGBB`, `#RRGGBBAA`,
 * `rgb()`, `rgba()`, `hsl()`, `hsla()`, and common CSS named colors).
 */
internal object SchemaColorUtil {

    private val NAMED_COLORS: Map<String, IntArray> = mapOf(
        "transparent" to intArrayOf(0, 0, 0, 0),
        "black" to intArrayOf(0, 0, 0, 255),
        "white" to intArrayOf(255, 255, 255, 255),
        "red" to intArrayOf(255, 0, 0, 255),
        "green" to intArrayOf(0, 128, 0, 255),
        "blue" to intArrayOf(0, 0, 255, 255),
        "yellow" to intArrayOf(255, 255, 0, 255),
        "cyan" to intArrayOf(0, 255, 255, 255),
        "aqua" to intArrayOf(0, 255, 255, 255),
        "magenta" to intArrayOf(255, 0, 255, 255),
        "fuchsia" to intArrayOf(255, 0, 255, 255),
        "silver" to intArrayOf(192, 192, 192, 255),
        "gold" to intArrayOf(255, 215, 0, 255),
        "gray" to intArrayOf(128, 128, 128, 255),
        "grey" to intArrayOf(128, 128, 128, 255),
        "orange" to intArrayOf(255, 165, 0, 255),
        "purple" to intArrayOf(128, 0, 128, 255),
        "pink" to intArrayOf(255, 192, 203, 255),
        "brown" to intArrayOf(165, 42, 42, 255),
        "navy" to intArrayOf(0, 0, 128, 255),
        "teal" to intArrayOf(0, 128, 128, 255),
        "olive" to intArrayOf(128, 128, 0, 255),
        "maroon" to intArrayOf(128, 0, 0, 255),
        "lime" to intArrayOf(0, 255, 0, 255),
        "indigo" to intArrayOf(75, 0, 130, 255),
        "violet" to intArrayOf(238, 130, 238, 255)
    )

    fun toHex(r: Int, g: Int, b: Int, a: Int = 255, includeAlpha: Boolean = a < 255): String {
        fun hex2(v: Int) = v.coerceIn(0, 255).toString(16).padStart(2, '0')
        return if (includeAlpha) {
            "#${hex2(r)}${hex2(g)}${hex2(b)}${hex2(a)}"
        } else {
            "#${hex2(r)}${hex2(g)}${hex2(b)}"
        }
    }

    fun parseCssOrHex(raw: String): IntArray? {
        val cleaned = raw.replace("!important", "", ignoreCase = true).trim()
        if (cleaned.isEmpty()) return null

        val lower = cleaned.lowercase()
        NAMED_COLORS[lower]?.let { return it.copyOf() }

        if ((lower.startsWith("rgba(") || lower.startsWith("rgb(")) && lower.endsWith(")")) {
            val inner = lower.substringAfter("(").removeSuffix(")").trim()
            return parseRgbFunction(inner)
        }

        if ((lower.startsWith("hsla(") || lower.startsWith("hsl(")) && lower.endsWith(")")) {
            val inner = lower.substringAfter("(").removeSuffix(")").trim()
            return parseHslFunction(inner)
        }

        if (cleaned.startsWith("#")) {
            return parseHexDigits(cleaned.removePrefix("#"))
        }

        return null
    }

    fun parseCssOrHexOrDefault(raw: String): IntArray {
        val trimmed = raw.trim()
        val lower = trimmed.lowercase()
        val candidate = if (
            trimmed.startsWith("#") ||
            lower.startsWith("rgb") ||
            lower.startsWith("hsl")
        ) {
            trimmed
        } else {
            NAMED_COLORS[lower]?.let { return it.copyOf() }
            "#$trimmed"
        }
        return parseCssOrHex(candidate) ?: intArrayOf(0, 0, 0, 255)
    }

    private fun parseHexDigits(hex: String): IntArray? = when (hex.length) {
        3 -> {
            val r = hex.substring(0, 1).repeat(2).toIntOrNull(16) ?: return null
            val g = hex.substring(1, 2).repeat(2).toIntOrNull(16) ?: return null
            val b = hex.substring(2, 3).repeat(2).toIntOrNull(16) ?: return null
            intArrayOf(r, g, b, 255)
        }
        4 -> {
            val r = hex.substring(0, 1).repeat(2).toIntOrNull(16) ?: return null
            val g = hex.substring(1, 2).repeat(2).toIntOrNull(16) ?: return null
            val b = hex.substring(2, 3).repeat(2).toIntOrNull(16) ?: return null
            val a = hex.substring(3, 4).repeat(2).toIntOrNull(16) ?: return null
            intArrayOf(r, g, b, a)
        }
        6 -> {
            val r = hex.substring(0, 2).toIntOrNull(16) ?: return null
            val g = hex.substring(2, 4).toIntOrNull(16) ?: return null
            val b = hex.substring(4, 6).toIntOrNull(16) ?: return null
            intArrayOf(r, g, b, 255)
        }
        8 -> {
            val r = hex.substring(0, 2).toIntOrNull(16) ?: return null
            val g = hex.substring(2, 4).toIntOrNull(16) ?: return null
            val b = hex.substring(4, 6).toIntOrNull(16) ?: return null
            val a = hex.substring(6, 8).toIntOrNull(16) ?: return null
            intArrayOf(r, g, b, a)
        }
        else -> null
    }

    private fun splitCssFunctionalArgs(inner: String): Pair<List<String>, String?>? {
        if (',' in inner) {
            val commaParts = inner.split(',').map { it.trim() }
            if (commaParts.size == 3) return commaParts to null
            if (commaParts.size == 4) return commaParts.subList(0, 3) to commaParts[3]
            return null
        }
        val slashIdx = inner.indexOf('/')
        val mainPart = if (slashIdx >= 0) inner.substring(0, slashIdx).trim() else inner.trim()
        val alphaPart = if (slashIdx >= 0) inner.substring(slashIdx + 1).trim() else null
        val spaceParts = mainPart.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (spaceParts.size != 3) return null
        return spaceParts to alphaPart
    }

    private fun parseAlphaChannel(raw: String): Int? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        val f = if (s.endsWith("%")) {
            val pct = s.removeSuffix("%").trim().toFloatOrNull() ?: return null
            (pct / 100f).coerceIn(0f, 1f)
        } else {
            val v = s.toFloatOrNull() ?: return null
            if (v > 1f) (v / 255f).coerceIn(0f, 1f) else v.coerceIn(0f, 1f)
        }
        return (f * 255f + 0.5f).toInt().coerceIn(0, 255)
    }

    private fun parseRgbChannel(raw: String): Int? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        return if (s.endsWith("%")) {
            val pct = s.removeSuffix("%").trim().toFloatOrNull() ?: return null
            ((pct / 100f) * 255f + 0.5f).toInt().coerceIn(0, 255)
        } else {
            val v = s.toFloatOrNull() ?: return null
            (v + 0.5f).toInt().coerceIn(0, 255)
        }
    }

    private fun parseRgbFunction(inner: String): IntArray? {
        val (channels, alphaRaw) = splitCssFunctionalArgs(inner) ?: return null
        val r = parseRgbChannel(channels[0]) ?: return null
        val g = parseRgbChannel(channels[1]) ?: return null
        val b = parseRgbChannel(channels[2]) ?: return null
        val a = if (alphaRaw != null) (parseAlphaChannel(alphaRaw) ?: return null) else 255
        return intArrayOf(r, g, b, a)
    }

    private fun parseHueDegrees(raw: String): Float? {
        val s = raw.trim().lowercase()
        val deg = when {
            s.endsWith("deg") -> s.removeSuffix("deg").trim().toFloatOrNull()
            s.endsWith("grad") -> s.removeSuffix("grad").trim().toFloatOrNull()?.let { it * 0.9f }
            s.endsWith("rad") -> s.removeSuffix("rad").trim().toFloatOrNull()?.let { it * 57.29578f }
            s.endsWith("turn") -> s.removeSuffix("turn").trim().toFloatOrNull()?.let { it * 360f }
            else -> s.toFloatOrNull()
        } ?: return null
        var norm = deg % 360f
        if (norm < 0f) norm += 360f
        return norm
    }

    private fun parseHslFunction(inner: String): IntArray? {
        val (channels, alphaRaw) = splitCssFunctionalArgs(inner) ?: return null
        val h = parseHueDegrees(channels[0]) ?: return null
        val s = ((channels[1].trim().removeSuffix("%").trim().toFloatOrNull() ?: return null) / 100f).coerceIn(0f, 1f)
        val l = ((channels[2].trim().removeSuffix("%").trim().toFloatOrNull() ?: return null) / 100f).coerceIn(0f, 1f)
        val a = if (alphaRaw != null) (parseAlphaChannel(alphaRaw) ?: return null) else 255
        val hNorm = h / 360f
        val rF: Float
        val gF: Float
        val bF: Float
        if (s == 0f) {
            rF = l
            gF = l
            bF = l
        } else {
            val q = if (l < 0.5f) l * (1f + s) else l + s - l * s
            val p = 2f * l - q
            rF = hueToRgb(p, q, hNorm + 1f / 3f)
            gF = hueToRgb(p, q, hNorm)
            bF = hueToRgb(p, q, hNorm - 1f / 3f)
        }
        return intArrayOf(
            (rF * 255f + 0.5f).toInt().coerceIn(0, 255),
            (gF * 255f + 0.5f).toInt().coerceIn(0, 255),
            (bF * 255f + 0.5f).toInt().coerceIn(0, 255),
            a
        )
    }

    private fun hueToRgb(p: Float, q: Float, tRaw: Float): Float {
        var t = tRaw
        if (t < 0f) t += 1f
        if (t > 1f) t -= 1f
        return when {
            t < 1f / 6f -> p + (q - p) * 6f * t
            t < 0.5f -> q
            t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
            else -> p
        }
    }
}
