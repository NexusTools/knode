@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nulllogger

import com.nexustools.knode.runtime.KNodeProcess
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@JsFun("() => typeof globalThis.window !== 'undefined' || typeof globalThis.WorkerGlobalScope !== 'undefined'")
private external fun wasmIsBrowserEnvironment(): Boolean

@JsFun("() => typeof globalThis.process !== 'undefined' && globalThis.process !== null && globalThis.process.stdout != null && globalThis.process.stdout.isTTY === true")
private external fun wasmIsNodeStdoutTty(): Boolean

@JsFun("(text) => { if (typeof globalThis.process !== 'undefined' && globalThis.process && globalThis.process.stdout && typeof globalThis.process.stdout.write === 'function') { globalThis.process.stdout.write(text); } else if (typeof globalThis.console !== 'undefined') { globalThis.console.log(text); } }")
private external fun wasmWriteStdout(text: String)

@JsFun("(text) => { if (typeof globalThis.process !== 'undefined' && globalThis.process && globalThis.process.stderr && typeof globalThis.process.stderr.write === 'function') { globalThis.process.stderr.write(text); } else if (typeof globalThis.console !== 'undefined') { globalThis.console.error(text); } }")
private external fun wasmWriteStderr(text: String)

@JsFun("() => []")
private external fun wasmNewArray(): JsAny

@JsFun("(arr, s) => { arr.push(s); }")
private external fun wasmPushString(arr: JsAny, s: String?)

@JsFun("(method, args) => { const c = globalThis.console; if (!c) return; const fn = c[method] || c.log; if (typeof fn === 'function') fn.apply(c, args); }")
private external fun wasmConsoleApply(method: String, args: JsAny)

internal actual object PlatformWebRuntime {
    private var inRelayDispatch: Boolean = false

    actual val consoleBridge: BrowserConsoleBridge = object : BrowserConsoleBridge {
        override fun logToConsole(method: String, args: List<Any?>) {
            val arr = wasmNewArray()
            for (arg in args) {
                wasmPushString(arr, arg?.toString())
            }
            wasmConsoleApply(method, arr)
        }
    }

    actual fun isBrowserEnvironment(): Boolean = wasmIsBrowserEnvironment()

    actual fun isNodeStdoutTty(): Boolean = wasmIsNodeStdoutTty()

    actual fun writeStdout(text: String) {
        val stdout = KNodeProcess.stdout
        if (stdout.isWritable) {
            stdout.write(text)
        } else {
            wasmWriteStdout(text)
        }
    }

    actual fun writeStderr(text: String) {
        val stderr = KNodeProcess.stderr
        if (stderr.isWritable) {
            stderr.write(text)
        } else {
            wasmWriteStderr(text)
        }
    }

    actual fun enterRelayDispatch(): Boolean {
        if (inRelayDispatch) return false
        inRelayDispatch = true
        return true
    }

    actual fun exitRelayDispatch() {
        inRelayDispatch = false
    }
}
