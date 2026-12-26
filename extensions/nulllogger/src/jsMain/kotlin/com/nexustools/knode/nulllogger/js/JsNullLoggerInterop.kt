package com.nexustools.knode.nulllogger.js

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.nulllogger.AnsiConsoleLoggerBackend
import com.nexustools.knode.nulllogger.ColoredText
import com.nexustools.knode.nulllogger.CompositeLoggerBackend
import com.nexustools.knode.nulllogger.LoggerLevel
import com.nexustools.knode.nulllogger.MemoryLoggerBackend
import com.nexustools.knode.nulllogger.NullLogger
import com.nexustools.knode.nulllogger.NullLoggerBackend
import com.nexustools.knode.nulllogger.NullLoggerEntry
import com.nexustools.knode.nulllogger.NullLoggerFormat
import com.nexustools.knode.nulllogger.NullLoggerMemoryBuffer
import com.nexustools.knode.nulllogger.NullLoggerRelay
import com.nexustools.knode.nulllogger.SilentLoggerBackend
import com.nexustools.knode.nulllogger.TextLoggerBackend

private val memoryBufferToJs: dynamic = js("new WeakMap()")
private val jsToCommonBackend: dynamic = js("new WeakMap()")
private val commonToJsBackend: dynamic = js("new WeakMap()")
private val jsToCommonRelay: dynamic = js("new WeakMap()")

internal fun LoggerLevel.toJs(): JsLoggerLevel = when (this) {
    LoggerLevel.GEARS -> JsLoggerLevel.GEARS
    LoggerLevel.DEBUGGING -> JsLoggerLevel.DEBUGGING
    LoggerLevel.PERFORMANCE -> JsLoggerLevel.PERFORMANCE
    LoggerLevel.TIMER -> JsLoggerLevel.TIMER
    LoggerLevel.INFORMATION -> JsLoggerLevel.INFORMATION
    LoggerLevel.WARNING -> JsLoggerLevel.WARNING
    LoggerLevel.ERROR -> JsLoggerLevel.ERROR
    LoggerLevel.FATAL -> JsLoggerLevel.FATAL
}

internal fun NullLoggerFormat.TagMode.toJs(): JsNullLoggerTagMode = when (this) {
    NullLoggerFormat.TagMode.DEFAULT -> JsNullLoggerTagMode.DEFAULT
    NullLoggerFormat.TagMode.NO_LINEDOWN -> JsNullLoggerTagMode.NO_LINEDOWN
    NullLoggerFormat.TagMode.NO_TIMESTAMP -> JsNullLoggerTagMode.NO_TIMESTAMP
}

internal fun ColoredText.toJs(): JsColoredText = JsColoredText(text, color)

internal fun NullLoggerEntry.toJs(): JsNullLoggerEntry = JsNullLoggerEntry(
    sequence = sequence.toDouble(),
    timestampMs = timestampMs.toDouble(),
    level = level.toJs(),
    scopes = scopes.toTypedArray(),
    rawScopes = rawScopes.toTypedArray(),
    message = message,
    renderedLine = renderedLine
)

internal fun NullLoggerMemoryBuffer.toJs(): JsNullLoggerMemoryBuffer {
    val existing = memoryBufferToJs.get(this)
    if (existing != null && existing !== undefined) {
        return existing.unsafeCast<JsNullLoggerMemoryBuffer>()
    }
    val wrapped = JsNullLoggerMemoryBuffer(capacity, minLevel?.toJs()).attachExisting(this)
    memoryBufferToJs.set(this, wrapped)
    return wrapped
}

internal fun unwrapSingleValue(value: Any?): Any? =
    if (value is JsColoredText) value.delegate else value

internal fun unwrapScopeList(scopes: Array<out Any>): List<Any> =
    scopes.map { unwrapSingleValue(it) ?: "" }

internal fun unwrapMessageList(messages: Array<out Any?>): List<Any?> =
    messages.map { unwrapSingleValue(it) }

internal fun wrapScopeToJs(scope: Any): Any =
    if (scope is ColoredText) scope.toJs() else scope

internal fun delegateBackendLog(
    backend: NullLoggerBackend,
    level: JsLoggerLevel,
    scopes: Array<Any>,
    messages: Array<Any?>
) {
    backend.log(level.toCommon(), unwrapScopeList(scopes), unwrapMessageList(messages))
}

internal fun extractFlattenedStrings(rawArgs: Array<Any?>): Array<String> {
    if (rawArgs.size == 1) {
        val first = rawArgs[0]
        if (first == null) return emptyArray()
        val dyn: dynamic = first
        if (js("Array.isArray")(dyn) as Boolean) {
            val len = (dyn.length as Number).toInt()
            val out = ArrayList<String>(len)
            for (i in 0 until len) {
                val elem = dyn[i]
                if (elem != null && elem !== undefined) {
                    out.add(elem.toString())
                }
            }
            return out.toTypedArray()
        }
    }
    val out = ArrayList<String>(rawArgs.size)
    for (item in rawArgs) {
        if (item != null) {
            out.add(item.toString())
        }
    }
    return out.toTypedArray()
}

internal fun extractFlattenedBackends(rawArgs: Array<Any?>): List<Any> {
    val source: Array<Any?> = if (rawArgs.size == 1) {
        val first = rawArgs[0]
        if (first == null) {
            emptyArray()
        } else {
            val dyn: dynamic = first
            if (js("Array.isArray")(dyn) as Boolean) {
                val len = (dyn.length as Number).toInt()
                Array(len) { i -> dyn[i] as Any? }
            } else {
                rawArgs
            }
        }
    } else {
        rawArgs
    }
    val out = ArrayList<Any>(source.size)
    for (item in source) {
        if (item != null) {
            out.add(item)
        }
    }
    return out
}

internal fun unwrapBackend(jsBackend: Any): NullLoggerBackend {
    val common: NullLoggerBackend? = when (jsBackend) {
        is JsAnsiConsoleLoggerBackend -> jsBackend.delegate
        is JsTextLoggerBackend -> jsBackend.delegate
        is JsSilentLoggerBackend -> jsBackend.delegate
        is JsMemoryLoggerBackend -> jsBackend.delegate
        is JsCompositeLoggerBackend -> jsBackend.delegate
        else -> null
    }
    if (common != null) {
        commonToJsBackend.set(common, jsBackend)
        return common
    }
    val cached = jsToCommonBackend.get(jsBackend)
    if (cached != null && cached !== undefined) {
        return cached.unsafeCast<NullLoggerBackend>()
    }
    val dyn: dynamic = jsBackend
    val idVal = dyn.id
    if (idVal == null || idVal === undefined || idVal.toString().isBlank()) {
        throw KNodeException("NullLoggerBackend must define a non-blank string 'id'", code = "ERR_INVALID_ARG_VALUE")
    }
    val hasLogFn = jsTypeOf(dyn.log) == "function"
    if (!hasLogFn) {
        throw KNodeException("NullLoggerBackend '${idVal}' must implement log(level, scopes, messages)", code = "ERR_INVALID_ARG_VALUE")
    }
    val adapter = object : NullLoggerBackend {
        override val id: String
            get() = dyn.id.toString()

        override val supportsColors: Boolean
            get() = dyn.supportsColors == true

        override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
            val jsScopes = scopes.map { wrapScopeToJs(it) }.toTypedArray()
            val jsMsgs = messages.map { if (it is ColoredText) it.toJs() else it }.toTypedArray()
            dyn.log(level.toJs(), jsScopes, jsMsgs)
        }
    }
    jsToCommonBackend.set(jsBackend, adapter)
    commonToJsBackend.set(adapter, jsBackend)
    return adapter
}

internal fun wrapBackend(backend: NullLoggerBackend): JsNullLoggerBackend {
    val cached = commonToJsBackend.get(backend)
    if (cached != null && cached !== undefined) {
        return cached.unsafeCast<JsNullLoggerBackend>()
    }
    val wrapped: JsNullLoggerBackend = when (backend) {
        is AnsiConsoleLoggerBackend -> JsAnsiConsoleLoggerBackend().attachExisting(backend)
        is TextLoggerBackend -> JsTextLoggerBackend().attachExisting(backend)
        is SilentLoggerBackend -> JsSilentLoggerBackend().attachExisting(backend)
        is MemoryLoggerBackend -> JsMemoryLoggerBackend().attachExisting(backend)
        is CompositeLoggerBackend -> JsCompositeLoggerBackend().attachExisting(backend)
        else -> object : JsNullLoggerBackend {
            override val id: String get() = backend.id
            override val supportsColors: Boolean get() = backend.supportsColors
            override fun log(level: JsLoggerLevel, scopes: Array<Any>, messages: Array<Any?>) {
                delegateBackendLog(backend, level, scopes, messages)
            }
        }
    }
    commonToJsBackend.set(backend, wrapped)
    jsToCommonBackend.set(wrapped, backend)
    return wrapped
}

internal fun unwrapRelay(relay: Any): NullLoggerRelay {
    if (relay is JsNullLoggerMemoryBuffer) {
        return relay.delegate
    }
    val cached = jsToCommonRelay.get(relay)
    if (cached != null && cached !== undefined) {
        return cached.unsafeCast<NullLoggerRelay>()
    }
    val dyn: dynamic = relay
    val hasOnLog = jsTypeOf(dyn.onLog) == "function"
    if (!hasOnLog) {
        throw KNodeException("NullLoggerRelay must implement onLog(entry)", code = "ERR_INVALID_ARG_VALUE")
    }
    val adapter = object : NullLoggerRelay {
        override val minLevel: LoggerLevel?
            get() {
                val raw = dyn.minLevel
                if (raw == null || raw === undefined) return null
                return resolveOptionalLevel(raw)
            }

        override fun onLog(entry: NullLoggerEntry) {
            dyn.onLog(entry.toJs())
        }
    }
    jsToCommonRelay.set(relay, adapter)
    return adapter
}

internal fun resolveOptionalLevel(raw: Any?): LoggerLevel? = when (raw) {
    null -> null
    is JsLoggerLevel -> raw.toCommon()
    is LoggerLevel -> raw
    is Int -> LoggerLevel.fromValue(raw.coerceIn(0, 7))
    is Number -> LoggerLevel.fromValue(raw.toInt().coerceIn(0, 7))
    else -> {
        val text = raw.toString()
        val num = text.toIntOrNull()
        if (num != null) {
            LoggerLevel.fromValue((7 - num).coerceIn(0, 7))
        } else {
            when (text.lowercase()) {
                "gears" -> LoggerLevel.GEARS
                "debug", "debugging" -> LoggerLevel.DEBUGGING
                "timer", "timers" -> LoggerLevel.TIMER
                "info", "information" -> LoggerLevel.INFORMATION
                "warn", "warning" -> LoggerLevel.WARNING
                "err", "error" -> LoggerLevel.ERROR
                "fatal", "silent" -> LoggerLevel.FATAL
                else -> LoggerLevel.PERFORMANCE
            }
        }
    }
}

internal fun resolveOptionalTagMode(raw: Any?): NullLoggerFormat.TagMode? = when (raw) {
    null -> null
    is JsNullLoggerTagMode -> raw.toCommon()
    is NullLoggerFormat.TagMode -> raw
    else -> {
        val name = raw.toString().uppercase()
        NullLoggerFormat.TagMode.entries.firstOrNull { it.name == name }
            ?: throw KNodeException("Unknown NullLoggerTagMode '$raw'", code = "ERR_INVALID_ARG_VALUE")
    }
}

internal fun applyJsConfigure(options: Any?) {
    if (options == null) {
        NullLogger.configure()
        return
    }
    if (options is JsNullLoggerConfigureOptions) {
        NullLogger.configure(
            minLevel = options.minLevel?.toCommon(),
            impl = options.impl,
            noColor = options.noColor,
            tagMode = options.tagMode?.toCommon()
        )
        return
    }
    val dyn: dynamic = options
    val rawMin = dyn.minLevel
    val rawImpl = dyn.impl
    val rawNoColor = dyn.noColor
    val rawTagMode = dyn.tagMode

    val minLevel = if (rawMin == null || rawMin === undefined) null else resolveOptionalLevel(rawMin)
    val impl = if (rawImpl == null || rawImpl === undefined) null else rawImpl.toString()
    val noColor = if (rawNoColor == null || rawNoColor === undefined) null else rawNoColor == true
    val tagMode = if (rawTagMode == null || rawTagMode === undefined) null else resolveOptionalTagMode(rawTagMode)

    NullLogger.configure(
        minLevel = minLevel,
        impl = impl,
        noColor = noColor,
        tagMode = tagMode
    )
}
