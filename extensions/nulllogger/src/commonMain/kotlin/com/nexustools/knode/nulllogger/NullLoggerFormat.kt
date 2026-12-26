package com.nexustools.knode.nulllogger

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.modules.util.UtilInspector

/**
 * Formatting utilities for timestamps, tags, scope chains, and inspected message values.
 */
class NullLoggerFormat(
    val tagMode: TagMode = TagMode.fromEnv(),
    private val clock: () -> Long = { KNodeEventLoop.current().hook.currentTimeMillis() }
) {
    /**
     * Tag formatting mode matching `LOGGER_NO_TIMESTAMP` and `LOGGER_NO_LINEDOWN`.
     */
    enum class TagMode {
        DEFAULT,
        NO_LINEDOWN,
        NO_TIMESTAMP;

        companion object {
            fun fromEnv(): TagMode = when {
                !PlatformNullLoggerState.getEnv("LOGGER_NO_TIMESTAMP").isNullOrEmpty() -> NO_TIMESTAMP
                !PlatformNullLoggerState.getEnv("LOGGER_NO_LINEDOWN").isNullOrEmpty() -> NO_LINEDOWN
                else -> DEFAULT
            }
        }
    }

    /**
     * Returns the current epoch millisecond timestamp from this format's [clock].
     */
    internal fun nowMs(): Long = clock()

    /**
     * Formats the level tag header for [level] using [tagMode] and [clock].
     */
    fun formatTag(level: LoggerLevel): String = formatTag(level.levelLabel())

    /**
     * Formats the level tag header for a raw [levelLabel] string.
     */
    fun formatTag(levelLabel: String): String = when (tagMode) {
        TagMode.NO_TIMESTAMP -> "[$levelLabel] "
        TagMode.NO_LINEDOWN -> "[$levelLabel ${formatDate(clock())}] "
        TagMode.DEFAULT -> "[$levelLabel ${formatDate(clock())}]\n"
    }

    /**
     * Formats a parsed scope list (`String` or [ColoredText]) as `*scope1* *scope2*`.
     */
    fun formatScopes(
        scopes: List<Any>,
        colorize: ((ColoredText) -> String)? = null
    ): String {
        if (scopes.isEmpty()) return ""
        val sb = StringBuilder()
        for (scope in scopes) {
            val token = when (scope) {
                is ColoredText -> {
                    if (scope.text.isEmpty()) continue
                    val starred = "*${scope.text}*"
                    colorize?.invoke(scope.withText(starred)) ?: starred
                }
                else -> {
                    val s = scope.toString()
                    if (s.isEmpty()) continue
                    "*$s*"
                }
            }
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(token)
        }
        return sb.toString()
    }

    /**
     * Formats [messages] into a single body string, inspecting non-string objects via `:modules:util`.
     */
    fun formatMessages(
        messages: List<Any?>,
        colors: Boolean,
        colorize: ((ColoredText) -> String)? = null
    ): String {
        if (messages.isEmpty()) return ""
        val opts = KNodeUtilInspectOptions(colors = colors)
        val sb = StringBuilder()
        for (item in messages) {
            if (sb.isNotEmpty()) sb.append(' ')
            when (item) {
                is String -> sb.append(item)
                is ColoredText -> sb.append(colorize?.invoke(item) ?: item.text)
                is Throwable -> sb.append("${item.message ?: item::class.simpleName ?: "Throwable"}\n${item.stackTraceToString()}")
                else -> sb.append(UtilInspector.inspect(item, opts))
            }
        }
        return sb.toString()
    }

    /**
     * Formats a complete log line with tag, scopes, messages, and trailing `\n\n`.
     */
    fun formatLine(
        level: LoggerLevel,
        scopes: List<Any>,
        messages: List<Any?>,
        colors: Boolean = false,
        tagColorize: ((LoggerLevel, String) -> String)? = null,
        textColorize: ((ColoredText) -> String)? = null
    ): String {
        val rawTag = formatTag(level)
        val tag = tagColorize?.invoke(level, rawTag) ?: rawTag
        val scopePart = formatScopes(scopes, textColorize)
        val msgPart = formatMessages(messages, colors = colors, colorize = textColorize)
        val body = when {
            scopePart.isNotEmpty() && msgPart.isNotEmpty() -> "$scopePart $msgPart"
            scopePart.isNotEmpty() -> scopePart
            else -> msgPart
        }
        return "$tag$body\n\n"
    }

    companion object {
        private val MONTHS = arrayOf(
            "Jan", "Feb", "Mar", "Apr", "May", "Jun",
            "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
        )
        private val SCOPE_REGEX = Regex("^(\\w+):(.+)$")

        fun default(): NullLoggerFormat = NullLoggerFormat()

        /**
         * Parses `color:Name` scope entries into [ColoredText], leaving plain entries as [String].
         */
        fun parseScopes(scopes: List<String>): List<Any> {
            if (scopes.isEmpty()) return emptyList()
            return scopes.map { scope ->
                val match = SCOPE_REGEX.matchEntire(scope)
                if (match != null) {
                    val colorSpec = match.groupValues[1]
                    val name = match.groupValues[2]
                    val colored = ColoredText(name, colorSpec)
                    colored
                } else {
                    scope
                }
            }
        }

        /**
         * Strips `color:` prefix from a single scope entry if present, returning its plain display text.
         */
        fun plainScopeName(scope: Any): String = when (scope) {
            is ColoredText -> scope.text
            is String -> SCOPE_REGEX.matchEntire(scope)?.groupValues?.get(2) ?: scope
            else -> scope.toString()
        }

        /**
         * Formats [epochMillis] (UTC) as `MMM d yyyy HH:mm:ss.SSS`.
         */
        fun formatDate(epochMillis: Long): String {
            val totalSeconds = floorDiv(epochMillis, 1000L)
            val millis = floorMod(epochMillis, 1000L).toInt()
            val daysSinceEpoch = floorDiv(totalSeconds, 86_400L)
            val secondsOfDay = floorMod(totalSeconds, 86_400L).toInt()

            val hour = secondsOfDay / 3600
            val minute = (secondsOfDay % 3600) / 60
            val second = secondsOfDay % 60

            // Howard Hinnant's civil-from-days algorithm
            val z = daysSinceEpoch + 719468L
            val era = (if (z >= 0) z else z - 146096L) / 146097L
            val doe = (z - era * 146097L).toInt()
            val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
            val y = yoe + era * 400L
            val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
            val mp = (5 * doy + 2) / 153
            val day = doy - (153 * mp + 2) / 5 + 1
            val month = mp + (if (mp < 10) 3 else -9)
            val year = y + (if (month <= 2) 1 else 0)

            return "${MONTHS[month - 1]} $day $year ${pad2(hour)}:${pad2(minute)}:${pad2(second)}.${pad3(millis)}"
        }

        private fun floorDiv(a: Long, b: Long): Long {
            val q = a / b
            return if ((a xor b) < 0L && q * b != a) q - 1L else q
        }

        private fun floorMod(a: Long, b: Long): Long = a - floorDiv(a, b) * b

        private fun pad2(v: Int): String = if (v < 10) "0$v" else v.toString()

        private fun pad3(v: Int): String = when {
            v < 10 -> "00$v"
            v < 100 -> "0$v"
            else -> v.toString()
        }
    }
}
