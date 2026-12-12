@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.aitooling

import com.nexustools.knode.nodejs.KNodeNodeJsRuntime
import com.nexustools.knode.web.KNodeWebRuntime
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop

@JsFun("() => typeof process !== 'undefined' && process != null && process.versions != null && process.versions.node != null")
private external fun isWasmNodeJsEnv(): Boolean

internal actual fun ensureAiToolingTestPlatformInstalled() {
    if (isWasmNodeJsEnv()) {
        KNodeNodeJsRuntime.install()
    } else {
        KNodeWebRuntime.install()
    }
}
