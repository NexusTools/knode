@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.aitooling.internal

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop

@JsFun("() => typeof globalThis.window !== 'undefined' || typeof globalThis.WorkerGlobalScope !== 'undefined'")
private external fun wasmIsBrowserEnvironment(): Boolean

internal actual object PlatformAiTooling {
    actual fun isBrowserEnvironment(): Boolean = wasmIsBrowserEnvironment()
}
