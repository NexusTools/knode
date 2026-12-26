@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.codeanalysis

import com.nexustools.knode.nodejs.KNodeNodeJsRuntime
import com.nexustools.knode.web.KNodeWebRuntime
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop

@JsFun("() => typeof globalThis.window !== 'undefined' || typeof globalThis.WorkerGlobalScope !== 'undefined'")
private external fun wasmIsBrowserEnv(): Boolean

internal actual object CodeAnalysisTestBootstrap {
    actual fun ensureRuntimeInstalled() {
        if (wasmIsBrowserEnv()) {
            KNodeWebRuntime.install()
        } else {
            KNodeNodeJsRuntime.install()
        }
    }

    actual fun hasWorkingFileSystem(): Boolean = !wasmIsBrowserEnv()
}
