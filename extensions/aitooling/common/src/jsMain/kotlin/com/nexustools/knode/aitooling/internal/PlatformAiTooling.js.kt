package com.nexustools.knode.aitooling.internal

actual object PlatformAiTooling {
    actual fun isBrowserEnvironment(): Boolean =
        js("typeof globalThis.window !== 'undefined' || typeof globalThis.WorkerGlobalScope !== 'undefined'") as Boolean
}
