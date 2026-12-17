package com.nexustools.knode.conformance

import com.nexustools.knode.nodejs.KNodeNodeJsRuntime
import com.nexustools.knode.web.KNodeWebRuntime
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => typeof process !== 'undefined' && process != null && process.versions != null && process.versions.node != null")
private external fun wasmIsNodeJsRuntime(): Boolean

actual object ConformancePlatformSupport {
    actual val isNodeJs: Boolean
        get() = wasmIsNodeJsRuntime()

    actual val isBrowserSandbox: Boolean
        get() = !wasmIsNodeJsRuntime()

    actual val isIosSandbox: Boolean = false
    actual val isAndroidHost: Boolean = false

    actual fun installRuntime() {
        if (wasmIsNodeJsRuntime()) {
            KNodeNodeJsRuntime.install()
        } else {
            KNodeWebRuntime.install()
        }
    }
}
