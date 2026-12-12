package com.nexustools.knode.nulllogger

import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.modules.util.UtilInspector

internal interface BrowserConsoleBridge {
    fun logToConsole(method: String, args: List<Any?>)
}

internal class BrowserConsoleBackend(
    private val consoleBridge: BrowserConsoleBridge = PlatformWebRuntime.consoleBridge,
    private val format: NullLoggerFormat = NullLoggerFormat.default()
) : NullLoggerBackend {
    override val id: String = ID

    override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
        if (level.value < NullLogger.minLevel().value) return
        val method = mapConsoleMethod(level)
        val fmt = StringBuilder()
        val args = ArrayList<Any?>()

        val tagText = format.formatTag(level).trimEnd('\n', ' ')
        val tagCss = levelCss(level)
        if (tagCss != null) {
            fmt.append("%c").append(escapePercent(tagText)).append("%c")
            args.add("color:$tagCss;font-weight:bold")
            args.add("color:inherit;font-weight:normal")
        } else {
            fmt.append(escapePercent(tagText))
        }

        for (scope in scopes) {
            when (scope) {
                is ColoredText -> {
                    if (scope.text.isEmpty()) continue
                    val css = scope.toCssColor()
                    if (css != null) {
                        fmt.append(" %c*").append(escapePercent(scope.text)).append("*%c")
                        args.add("color:$css")
                        args.add("color:inherit")
                    } else {
                        fmt.append(" *").append(escapePercent(scope.text)).append('*')
                    }
                }
                else -> {
                    val s = scope.toString()
                    if (s.isEmpty()) continue
                    fmt.append(" *").append(escapePercent(s)).append('*')
                }
            }
        }

        val inspectOpts = KNodeUtilInspectOptions(colors = false)
        for (item in messages) {
            fmt.append(' ')
            when (item) {
                is ColoredText -> {
                    val css = item.toCssColor()
                    if (css != null) {
                        fmt.append("%c").append(escapePercent(item.text)).append("%c")
                        args.add("color:$css")
                        args.add("color:inherit")
                    } else {
                        fmt.append("%s")
                        args.add(item.text)
                    }
                }
                is String -> {
                    fmt.append("%s")
                    args.add(item)
                }
                else -> {
                    fmt.append("%s")
                    args.add(UtilInspector.inspect(item, inspectOpts))
                }
            }
        }

        val callArgs = ArrayList<Any?>(1 + args.size)
        callArgs.add(fmt.toString())
        callArgs.addAll(args)
        consoleBridge.logToConsole(method, callArgs)
    }

    internal fun mapConsoleMethod(level: LoggerLevel): String = when (level) {
        LoggerLevel.GEARS, LoggerLevel.DEBUGGING -> "debug"
        LoggerLevel.PERFORMANCE, LoggerLevel.TIMER, LoggerLevel.INFORMATION -> "info"
        LoggerLevel.WARNING -> "warn"
        LoggerLevel.ERROR, LoggerLevel.FATAL -> "error"
    }

    private fun levelCss(level: LoggerLevel): String? = when (level) {
        LoggerLevel.GEARS -> "#666666"
        LoggerLevel.DEBUGGING -> "#888888"
        LoggerLevel.PERFORMANCE, LoggerLevel.TIMER -> "#2472c8"
        LoggerLevel.INFORMATION -> null
        LoggerLevel.WARNING -> "#b58900"
        LoggerLevel.ERROR, LoggerLevel.FATAL -> "#cd3131"
    }

    private fun escapePercent(s: String): String = s.replace("%", "%%")

    companion object {
        const val ID: String = "browser-console"
    }
}
