@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.webrtc.internal

@JsFun("() => Date.now()")
private external fun wasmWebRtcDateNow(): Double

internal actual fun webRtcCurrentEpochMs(): Long = wasmWebRtcDateNow().toLong()
