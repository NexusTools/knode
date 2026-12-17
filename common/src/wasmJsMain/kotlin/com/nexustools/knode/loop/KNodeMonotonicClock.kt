@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.loop

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop

@JsFun("() => (typeof globalThis.performance !== 'undefined' && typeof globalThis.performance.now === 'function') ? globalThis.performance.now() : Date.now()")
private external fun wasmPerformanceNowMillis(): Double

internal actual fun knodeMonotonicNanos(): Long =
    (wasmPerformanceNowMillis() * 1_000_000.0).toLong()
