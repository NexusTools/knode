package com.nexustools.knode.loop

internal actual fun knodeMonotonicNanos(): Long {
    val ms = js(
        "(typeof globalThis.performance !== 'undefined' && typeof globalThis.performance.now === 'function') ? globalThis.performance.now() : Date.now()"
    ).unsafeCast<Double>()
    return (ms * 1_000_000.0).toLong()
}
