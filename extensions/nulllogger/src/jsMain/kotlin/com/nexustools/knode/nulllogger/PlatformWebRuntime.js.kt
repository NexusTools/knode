package com.nexustools.knode.nulllogger

import com.nexustools.knode.runtime.KNodeProcess

internal actual object PlatformWebRuntime {
    actual val consoleBridge: BrowserConsoleBridge = object : BrowserConsoleBridge {
        override fun logToConsole(method: String, args: List<Any?>) {
            val c: dynamic = js("globalThis.console")
            if (c == null || c === undefined) return
            val jsArgs = args.map { it?.toString() }.toTypedArray()
            val fn: dynamic = c[method] ?: c["log"]
            if (fn != null && fn !== undefined) {
                fn.apply(c, jsArgs)
            }
        }
    }

    actual fun isBrowserEnvironment(): Boolean =
        js("typeof globalThis.window !== 'undefined' || typeof globalThis.WorkerGlobalScope !== 'undefined'") as Boolean

    actual fun isNodeStdoutTty(): Boolean =
        js("typeof globalThis.process !== 'undefined' && globalThis.process !== null && globalThis.process.stdout != null && globalThis.process.stdout.isTTY === true") as Boolean

    actual fun writeStdout(text: String) {
        val stdout = KNodeProcess.stdout
        if (stdout.isWritable) {
            stdout.write(text)
            return
        }
        val hasNodeStdout = js("typeof globalThis.process !== 'undefined' && globalThis.process !== null && globalThis.process.stdout != null && typeof globalThis.process.stdout.write === 'function'") as Boolean
        if (hasNodeStdout) {
            js("globalThis.process.stdout").write(text)
        } else {
            js("globalThis.console && globalThis.console.log(text)")
        }
    }

    actual fun writeStderr(text: String) {
        val stderr = KNodeProcess.stderr
        if (stderr.isWritable) {
            stderr.write(text)
            return
        }
        val hasNodeStderr = js("typeof globalThis.process !== 'undefined' && globalThis.process !== null && globalThis.process.stderr != null && typeof globalThis.process.stderr.write === 'function'") as Boolean
        if (hasNodeStderr) {
            js("globalThis.process.stderr").write(text)
        } else {
            js("globalThis.console && globalThis.console.error(text)")
        }
    }

    actual fun enterRelayDispatch(): Boolean {
        val s = PlatformNullLoggerState.stateStore()
        if (s.inRelayDispatch == true) return false
        s.inRelayDispatch = true
        return true
    }

    actual fun exitRelayDispatch() {
        PlatformNullLoggerState.stateStore().inRelayDispatch = false
    }
}
