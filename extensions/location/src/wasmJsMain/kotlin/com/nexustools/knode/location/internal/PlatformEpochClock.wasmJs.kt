@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.location.internal

@JsFun("() => Date.now()")
private external fun wasmDateNow(): Double

internal actual fun platformCurrentEpochMs(): Long = wasmDateNow().toLong()
