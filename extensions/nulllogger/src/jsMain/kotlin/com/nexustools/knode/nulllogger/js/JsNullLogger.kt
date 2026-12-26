@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.nulllogger.js

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.nulllogger.LoggerLevel
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise

/**
 * Structured, scoped logger exported as `NullLogger` in the `nulllogger` v2 ESM package.
 *
 * Scopes may use `"color:Name"` prefixes (e.g. `"cyan:HTTP"`, `"x2a:Cache"`), which are
 * parsed into [JsColoredText] and rendered by color-capable backends.
 */
@JsExport
@JsName("NullLogger")
class JsNullLogger(
    @Suppress("UNUSED_PARAMETER") vararg scopes: String
) {
    internal var delegate: NullLogger = NullLogger(
        *extractFlattenedStrings(js("Array.prototype.slice.call(arguments)").unsafeCast<Array<Any?>>())
    )
        private set

    internal fun attachExisting(existing: NullLogger): JsNullLogger {
        delegate = existing
        return this
    }

    /**
     * Snapshot of the raw scope strings attached to this logger instance.
     */
    val scopes: Array<String>
        get() = delegate.scopes.toTypedArray()

    @JsExport.Ignore
    fun gears(vararg messages: Any?): JsNullLogger {
        delegate.gears(*unwrapMessageList(messages).toTypedArray())
        return this
    }

    @JsName("gears")
    fun jsGears(@Suppress("UNUSED_PARAMETER") messages: Array<Any?>): JsNullLogger {
        val rawArgs = js("Array.prototype.slice.call(arguments)").unsafeCast<Array<Any?>>()
        delegate.gears(*unwrapMessageList(rawArgs).toTypedArray())
        return this
    }

    @JsExport.Ignore
    fun debugging(vararg messages: Any?): JsNullLogger {
        delegate.debugging(*unwrapMessageList(messages).toTypedArray())
        return this
    }

    @JsName("debugging")
    fun jsDebugging(@Suppress("UNUSED_PARAMETER") messages: Array<Any?>): JsNullLogger {
        val rawArgs = js("Array.prototype.slice.call(arguments)").unsafeCast<Array<Any?>>()
        delegate.debugging(*unwrapMessageList(rawArgs).toTypedArray())
        return this
    }

    @JsExport.Ignore
    fun debug(vararg messages: Any?): JsNullLogger {
        delegate.debug(*unwrapMessageList(messages).toTypedArray())
        return this
    }

    @JsName("debug")
    fun jsDebug(@Suppress("UNUSED_PARAMETER") messages: Array<Any?>): JsNullLogger {
        val rawArgs = js("Array.prototype.slice.call(arguments)").unsafeCast<Array<Any?>>()
        delegate.debug(*unwrapMessageList(rawArgs).toTypedArray())
        return this
    }

    @JsExport.Ignore
    fun performance(vararg messages: Any?): JsNullLogger {
        delegate.performance(*unwrapMessageList(messages).toTypedArray())
        return this
    }

    @JsName("performance")
    fun jsPerformance(@Suppress("UNUSED_PARAMETER") messages: Array<Any?>): JsNullLogger {
        val rawArgs = js("Array.prototype.slice.call(arguments)").unsafeCast<Array<Any?>>()
        delegate.performance(*unwrapMessageList(rawArgs).toTypedArray())
        return this
    }

    @JsExport.Ignore
    fun perf(vararg messages: Any?): JsNullLogger {
        delegate.perf(*unwrapMessageList(messages).toTypedArray())
        return this
    }

    @JsName("perf")
    fun jsPerf(@Suppress("UNUSED_PARAMETER") messages: Array<Any?>): JsNullLogger {
        val rawArgs = js("Array.prototype.slice.call(arguments)").unsafeCast<Array<Any?>>()
        delegate.perf(*unwrapMessageList(rawArgs).toTypedArray())
        return this
    }

    @JsExport.Ignore
    fun information(vararg messages: Any?): JsNullLogger {
        delegate.information(*unwrapMessageList(messages).toTypedArray())
        return this
    }

    @JsName("information")
    fun jsInformation(@Suppress("UNUSED_PARAMETER") messages: Array<Any?>): JsNullLogger {
        val rawArgs = js("Array.prototype.slice.call(arguments)").unsafeCast<Array<Any?>>()
        delegate.information(*unwrapMessageList(rawArgs).toTypedArray())
        return this
    }

    @JsExport.Ignore
    fun info(vararg messages: Any?): JsNullLogger {
        delegate.info(*unwrapMessageList(messages).toTypedArray())
        return this
    }

    @JsName("info")
    fun jsInfo(@Suppress("UNUSED_PARAMETER") messages: Array<Any?>): JsNullLogger {
        val rawArgs = js("Array.prototype.slice.call(arguments)").unsafeCast<Array<Any?>>()
        delegate.info(*unwrapMessageList(rawArgs).toTypedArray())
        return this
    }

    @JsExport.Ignore
    fun warning(vararg messages: Any?): JsNullLogger {
        delegate.warning(*unwrapMessageList(messages).toTypedArray())
        return this
    }

    @JsName("warning")
    fun jsWarning(@Suppress("UNUSED_PARAMETER") messages: Array<Any?>): JsNullLogger {
        val rawArgs = js("Array.prototype.slice.call(arguments)").unsafeCast<Array<Any?>>()
        delegate.warning(*unwrapMessageList(rawArgs).toTypedArray())
        return this
    }

    @JsExport.Ignore
    fun warn(vararg messages: Any?): JsNullLogger {
        delegate.warn(*unwrapMessageList(messages).toTypedArray())
        return this
    }

    @JsName("warn")
    fun jsWarn(@Suppress("UNUSED_PARAMETER") messages: Array<Any?>): JsNullLogger {
        val rawArgs = js("Array.prototype.slice.call(arguments)").unsafeCast<Array<Any?>>()
        delegate.warn(*unwrapMessageList(rawArgs).toTypedArray())
        return this
    }

    @JsExport.Ignore
    fun error(vararg messages: Any?): JsNullLogger {
        delegate.error(*unwrapMessageList(messages).toTypedArray())
        return this
    }

    @JsName("error")
    fun jsError(@Suppress("UNUSED_PARAMETER") messages: Array<Any?>): JsNullLogger {
        val rawArgs = js("Array.prototype.slice.call(arguments)").unsafeCast<Array<Any?>>()
        delegate.error(*unwrapMessageList(rawArgs).toTypedArray())
        return this
    }

    @JsExport.Ignore
    fun fatal(vararg messages: Any?): Nothing {
        delegate.fatal(*unwrapMessageList(messages).toTypedArray())
    }

    @JsName("fatal")
    fun jsFatal(@Suppress("UNUSED_PARAMETER") messages: Array<Any?>): Nothing {
        val rawArgs = js("Array.prototype.slice.call(arguments)").unsafeCast<Array<Any?>>()
        delegate.fatal(*unwrapMessageList(rawArgs).toTypedArray())
    }

    /**
     * Measures execution of synchronous or Promise-returning [fn] under a child scope named [name].
     * Returns `this` for synchronous callbacks, or a [Promise] resolving to the callback result.
     */
    fun timer(name: String, fn: (JsNullLogger) -> Any?): Any? {
        val child = extend(name)
        NullLogger.log(LoggerLevel.TIMER, child.delegate, listOf("Running function", name))
        val startNanos = KNodeEventLoop.current().hook.monotonicNanos()
        val result: Any?
        try {
            result = fn(child)
        } catch (err: Throwable) {
            finishTimer(child, name, startNanos, err)
            throw err
        }
        if (isThenable(result)) {
            return Promise<Any?> { resolve, reject ->
                Promise.resolve(result).then(
                    onFulfilled = { value ->
                        finishTimer(child, name, startNanos)
                        resolve(value)
                    },
                    onRejected = { err ->
                        finishTimer(child, name, startNanos, err)
                        reject(err)
                    }
                )
            }
        }
        finishTimer(child, name, startNanos)
        return this
    }

    /**
     * Measures asynchronous execution of [fn] under a child scope named [name], returning a [Promise].
     */
    fun timerAsync(name: String, fn: (JsNullLogger) -> Any?): Promise<Any?> {
        val child = extend(name)
        NullLogger.log(LoggerLevel.TIMER, child.delegate, listOf("Starting function", name))
        val startNanos = KNodeEventLoop.current().hook.monotonicNanos()
        return Promise { resolve, reject ->
            try {
                val result = fn(child)
                Promise.resolve(result).then(
                    onFulfilled = { value ->
                        finishTimer(child, name, startNanos)
                        resolve(value)
                    },
                    onRejected = { err ->
                        finishTimer(child, name, startNanos, err)
                        reject(err)
                    }
                )
            } catch (err: Throwable) {
                finishTimer(child, name, startNanos, err)
                reject(err)
            }
        }
    }

    /**
     * Returns a new [JsNullLogger] with [extraScopes] appended to this logger's scopes.
     */
    fun extend(@Suppress("UNUSED_PARAMETER") vararg extraScopes: String): JsNullLogger {
        val resolved = extractFlattenedStrings(
            js("Array.prototype.slice.call(arguments)").unsafeCast<Array<Any?>>()
        )
        return JsNullLogger().attachExisting(delegate.extend(*resolved))
    }

    /**
     * Executes [block] with a temporary child logger scoped with [name].
     */
    fun group(name: String, block: (JsNullLogger) -> Unit): JsNullLogger {
        block(extend(name))
        return this
    }

    /**
     * Replaces the scope at [index] (negative indices count from the end, default `-1`).
     */
    fun updateScopeName(scope: String, index: Int = -1): JsNullLogger {
        delegate.updateScopeName(scope, index)
        return this
    }

    /**
     * Returns the raw scope string at [index] (negative indices count from the end, default `-1`),
     * or `null` if [index] is out of bounds.
     */
    fun scopeName(index: Int = -1): String? = delegate.scopeName(index)

    private fun finishTimer(child: JsNullLogger, name: String, startNanos: Long, err: Throwable? = null) {
        if (err != null) {
            NullLogger.log(LoggerLevel.ERROR, child.delegate, listOf("Function", name, "errored:", err))
        }
        val elapsedMs = ((KNodeEventLoop.current().hook.monotonicNanos() - startNanos) / 1_000_000L).coerceAtLeast(0L)
        NullLogger.log(LoggerLevel.TIMER, child.delegate, listOf("Function", name, "took ${elapsedMs}ms."))
    }

    private fun isThenable(value: Any?): Boolean {
        if (value == null) return false
        return js("(v) => v != null && (typeof v === 'object' || typeof v === 'function') && typeof v.then === 'function'")(value) as Boolean
    }

    companion object {
        @JsStatic
        var active: JsNullLoggerBackend
            get() = wrapBackend(NullLogger.active)
            set(value) {
                NullLogger.active = unwrapBackend(value)
            }

        @JsStatic
        var exitHandler: (Int) -> Unit
            get() {
                val handler = NullLogger.exitHandler
                return { code -> handler(code) }
            }
            set(value) {
                NullLogger.exitHandler = { code ->
                    value(code)
                    throw KNodeException("Process exited with code $code", code = "ERR_PROCESS_EXITED")
                }
            }

        @JsStatic
        fun configure(options: Any? = null) {
            applyJsConfigure(options)
        }

        @JsStatic
        fun reset() {
            NullLogger.reset()
        }

        @JsStatic
        fun minLevel(): JsLoggerLevel = NullLogger.minLevel().toJs()

        @JsStatic
        fun setMinLevel(level: Any) {
            when (level) {
                is JsLoggerLevel -> NullLogger.setMinLevel(level.toCommon())
                is LoggerLevel -> NullLogger.setMinLevel(level)
                is Int -> NullLogger.setMinLevel(level)
                is Number -> NullLogger.setMinLevel(level.toInt())
                else -> NullLogger.setMinLevel(level.toString())
            }
        }

        @JsStatic
        fun impl(): String = NullLogger.impl()

        @JsStatic
        fun makeColored(text: String, color: Any): JsColoredText = JsColoredText(text, color)

        @JsStatic
        fun registerBackend(id: String, factory: () -> JsNullLoggerBackend) {
            NullLogger.registerBackend(id) { unwrapBackend(factory()) }
        }

        @JsStatic
        fun addRelay(relay: Any): () -> Unit =
            NullLogger.addRelay(unwrapRelay(relay))

        @JsStatic
        fun removeRelay(relay: Any) {
            NullLogger.removeRelay(unwrapRelay(relay))
        }

        @JsStatic
        fun clearRelays() {
            NullLogger.clearRelays()
        }

        @JsStatic
        fun log(
            level: JsLoggerLevel,
            loggerOrScopes: Any? = null,
            messages: Array<Any?> = emptyArray(),
            backend: JsNullLoggerBackend? = null
        ) {
            val resolvedScopes: Any? = when {
                loggerOrScopes == null -> null
                loggerOrScopes is JsNullLogger -> loggerOrScopes.delegate
                loggerOrScopes is Array<*> -> loggerOrScopes.toList()
                js("Array.isArray")(loggerOrScopes) as Boolean -> {
                    val arr: dynamic = loggerOrScopes
                    val len = (arr.length as Number).toInt()
                    List<Any?>(len) { i -> arr[i] }
                }
                else -> loggerOrScopes
            }
            val unwrappedMessages = unwrapMessageList(messages)
            if (backend != null) {
                NullLogger.log(level.toCommon(), resolvedScopes, unwrappedMessages, unwrapBackend(backend))
            } else {
                NullLogger.log(level.toCommon(), resolvedScopes, unwrappedMessages)
            }
        }

        @JsExport.Ignore
        fun gears(vararg messages: Any?) {
            NullLogger.gears(*unwrapMessageList(messages).toTypedArray())
        }

        @JsStatic
        @JsName("gears")
        val jsGears: (Array<Any?>) -> Unit = staticLogFn(LoggerLevel.GEARS)

        @JsExport.Ignore
        fun debugging(vararg messages: Any?) {
            NullLogger.debugging(*unwrapMessageList(messages).toTypedArray())
        }

        @JsStatic
        @JsName("debugging")
        val jsDebugging: (Array<Any?>) -> Unit = staticLogFn(LoggerLevel.DEBUGGING)

        @JsExport.Ignore
        fun debug(vararg messages: Any?) {
            NullLogger.debug(*unwrapMessageList(messages).toTypedArray())
        }

        @JsStatic
        @JsName("debug")
        val jsDebug: (Array<Any?>) -> Unit = staticLogFn(LoggerLevel.DEBUGGING)

        @JsExport.Ignore
        fun performance(vararg messages: Any?) {
            NullLogger.performance(*unwrapMessageList(messages).toTypedArray())
        }

        @JsStatic
        @JsName("performance")
        val jsPerformance: (Array<Any?>) -> Unit = staticLogFn(LoggerLevel.PERFORMANCE)

        @JsExport.Ignore
        fun perf(vararg messages: Any?) {
            NullLogger.perf(*unwrapMessageList(messages).toTypedArray())
        }

        @JsStatic
        @JsName("perf")
        val jsPerf: (Array<Any?>) -> Unit = staticLogFn(LoggerLevel.PERFORMANCE)

        @JsExport.Ignore
        fun information(vararg messages: Any?) {
            NullLogger.information(*unwrapMessageList(messages).toTypedArray())
        }

        @JsStatic
        @JsName("information")
        val jsInformation: (Array<Any?>) -> Unit = staticLogFn(LoggerLevel.INFORMATION)

        @JsExport.Ignore
        fun info(vararg messages: Any?) {
            NullLogger.info(*unwrapMessageList(messages).toTypedArray())
        }

        @JsStatic
        @JsName("info")
        val jsInfo: (Array<Any?>) -> Unit = staticLogFn(LoggerLevel.INFORMATION)

        @JsExport.Ignore
        fun warning(vararg messages: Any?) {
            NullLogger.warning(*unwrapMessageList(messages).toTypedArray())
        }

        @JsStatic
        @JsName("warning")
        val jsWarning: (Array<Any?>) -> Unit = staticLogFn(LoggerLevel.WARNING)

        @JsExport.Ignore
        fun warn(vararg messages: Any?) {
            NullLogger.warn(*unwrapMessageList(messages).toTypedArray())
        }

        @JsStatic
        @JsName("warn")
        val jsWarn: (Array<Any?>) -> Unit = staticLogFn(LoggerLevel.WARNING)

        @JsExport.Ignore
        fun error(vararg messages: Any?) {
            NullLogger.error(*unwrapMessageList(messages).toTypedArray())
        }

        @JsStatic
        @JsName("error")
        val jsError: (Array<Any?>) -> Unit = staticLogFn(LoggerLevel.ERROR)

        @JsExport.Ignore
        fun fatal(vararg messages: Any?): Nothing {
            NullLogger.fatal(*unwrapMessageList(messages).toTypedArray())
        }

        @JsStatic
        @JsName("fatal")
        val jsFatal: (Array<Any?>) -> Nothing = staticFatalFn()

        private fun staticLogFn(level: LoggerLevel): (Array<Any?>) -> Unit {
            val dispatch: (Array<Any?>) -> Unit = { rawArgs ->
                NullLogger.log(level, null, unwrapMessageList(rawArgs))
            }
            return js("(dispatch) => function () { return dispatch(Array.prototype.slice.call(arguments)); }")(dispatch)
                .unsafeCast<(Array<Any?>) -> Unit>()
        }

        private fun staticFatalFn(): (Array<Any?>) -> Nothing {
            val dispatch: (Array<Any?>) -> Nothing = { rawArgs ->
                NullLogger.fatal(*unwrapMessageList(rawArgs).toTypedArray())
            }
            return js("(dispatch) => function () { return dispatch(Array.prototype.slice.call(arguments)); }")(dispatch)
                .unsafeCast<(Array<Any?>) -> Nothing>()
        }
    }
}
