@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeConsoleModule
import com.nexustools.knode.io.KNodeWritable
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 Web `globalThis.console` implementation for `node:console`.
 */
class WebConsoleModule private constructor(
    private val customStdout: KNodeWritable?,
    private val customStderr: KNodeWritable?
) : KNodeConsoleModule {
    constructor() : this(customStdout = null, customStderr = null)

    private val timers = mutableMapOf<String, Double>()
    private val counts = mutableMapOf<String, Int>()
    private var groupDepth = 0

    override fun log(vararg args: Any?) {
        emit(isErr = false, method = "log", args = args)
    }

    override fun info(vararg args: Any?) {
        emit(isErr = false, method = "info", args = args)
    }

    override fun warn(vararg args: Any?) {
        emit(isErr = true, method = "warn", args = args)
    }

    override fun error(vararg args: Any?) {
        emit(isErr = true, method = "error", args = args)
    }

    override fun debug(vararg args: Any?) {
        emit(isErr = false, method = "debug", args = args)
    }

    override fun trace(vararg args: Any?) {
        emit(isErr = true, method = "trace", args = args)
    }

    override fun assert(condition: Boolean, vararg args: Any?) {
        val rawConsole = WebPlatformBridge.consoleObject()
        if (customStderr == null && rawConsole != null) {
            val arr = WebPlatformBridge.newArray()
            WebPlatformBridge.arrayPush(arr, WebPlatformBridge.fromBoolean(condition))
            for (a in args) WebPlatformBridge.arrayPush(arr, WebHelpers.toJsValue(a))
            WebPlatformBridge.callApply(rawConsole, "assert", arr)
        } else if (!condition) {
            error("Assertion failed:", *args)
        }
    }

    override fun time(label: String) {
        val rawConsole = WebPlatformBridge.consoleObject()
        if (customStdout == null && rawConsole != null) {
            WebPlatformBridge.call1(rawConsole, "time", WebPlatformBridge.fromString(label))
        } else {
            timers[label] = WebPlatformBridge.performanceNow()
        }
    }

    override fun timeLog(label: String, vararg args: Any?) {
        val rawConsole = WebPlatformBridge.consoleObject()
        if (customStdout == null && rawConsole != null) {
            val arr = WebPlatformBridge.newArray()
            WebPlatformBridge.arrayPush(arr, WebPlatformBridge.fromString(label))
            for (a in args) WebPlatformBridge.arrayPush(arr, WebHelpers.toJsValue(a))
            WebPlatformBridge.callApply(rawConsole, "timeLog", arr)
        } else {
            val start = timers[label] ?: return
            val elapsed = WebPlatformBridge.performanceNow() - start
            val suffix = if (args.isEmpty()) "" else " " + WebHelpers.formatArgs(args)
            log("$label: ${elapsed}ms$suffix")
        }
    }

    override fun timeEnd(label: String) {
        val rawConsole = WebPlatformBridge.consoleObject()
        if (customStdout == null && rawConsole != null) {
            WebPlatformBridge.call1(rawConsole, "timeEnd", WebPlatformBridge.fromString(label))
        } else {
            val start = timers.remove(label) ?: return
            val elapsed = WebPlatformBridge.performanceNow() - start
            log("$label: ${elapsed}ms")
        }
    }

    override fun count(label: String) {
        val rawConsole = WebPlatformBridge.consoleObject()
        if (customStdout == null && rawConsole != null) {
            WebPlatformBridge.call1(rawConsole, "count", WebPlatformBridge.fromString(label))
        } else {
            val next = (counts[label] ?: 0) + 1
            counts[label] = next
            log("$label: $next")
        }
    }

    override fun countReset(label: String) {
        val rawConsole = WebPlatformBridge.consoleObject()
        if (customStdout == null && rawConsole != null) {
            WebPlatformBridge.call1(rawConsole, "countReset", WebPlatformBridge.fromString(label))
        } else {
            counts.remove(label)
        }
    }

    override fun group(vararg labels: Any?) {
        val rawConsole = WebPlatformBridge.consoleObject()
        if (customStdout == null && rawConsole != null) {
            callVariadic(rawConsole, "group", labels)
        } else {
            if (labels.isNotEmpty()) log(*labels)
            groupDepth++
        }
    }

    override fun groupEnd() {
        val rawConsole = WebPlatformBridge.consoleObject()
        if (customStdout == null && rawConsole != null) {
            WebPlatformBridge.call0(rawConsole, "groupEnd")
        } else if (groupDepth > 0) {
            groupDepth--
        }
    }

    override fun clear() {
        val rawConsole = WebPlatformBridge.consoleObject()
        if (customStdout == null && rawConsole != null) {
            WebPlatformBridge.call0(rawConsole, "clear")
        }
    }

    override fun createConsole(stdout: KNodeWritable, stderr: KNodeWritable): KNodeConsoleModule =
        WebConsoleModule(customStdout = stdout, customStderr = stderr)

    private fun emit(isErr: Boolean, method: String, args: Array<out Any?>) {
        val stream = if (isErr) customStderr else customStdout
        if (stream != null) {
            val indent = "  ".repeat(groupDepth)
            stream.write("$indent${WebHelpers.formatArgs(args)}\n")
            return
        }
        val rawConsole = WebPlatformBridge.consoleObject() ?: return
        callVariadic(rawConsole, method, args)
    }

    private fun callVariadic(rawConsole: JsAny, method: String, args: Array<out Any?>) {
        val arr = WebPlatformBridge.newArray()
        for (a in args) {
            WebPlatformBridge.arrayPush(arr, WebHelpers.toJsValue(a))
        }
        WebPlatformBridge.callApply(rawConsole, method, arr)
    }
}
