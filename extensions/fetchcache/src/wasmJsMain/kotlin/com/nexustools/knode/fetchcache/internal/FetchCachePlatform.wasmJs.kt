@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.fetchcache.internal

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop

@JsFun("() => typeof globalThis.window !== 'undefined' || typeof globalThis.WorkerGlobalScope !== 'undefined'")
private external fun wasmIsBrowserHttpCacheManaged(): Boolean

internal actual object FetchCachePlatform {
    actual val isBrowserHttpCacheManaged: Boolean
        get() = wasmIsBrowserHttpCacheManaged()
}
