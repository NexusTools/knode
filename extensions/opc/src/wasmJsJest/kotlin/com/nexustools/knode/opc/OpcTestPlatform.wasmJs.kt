@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.opc

import com.nexustools.knode.nodejs.KNodeNodeJsRuntime
import com.nexustools.knode.web.KNodeWebRuntime
import kotlin.JsFun

@JsFun("() => typeof process !== 'undefined' && process != null && process.versions != null && process.versions.node != null")
private external fun isWasmNodeJsEnv(): Boolean

internal actual fun ensureOpcTestPlatformInstalled() {
    if (isWasmNodeJsEnv()) {
        KNodeNodeJsRuntime.install()
    } else {
        KNodeWebRuntime.install()
    }
}

internal actual fun isBrowserTestEnvironment(): Boolean = !isWasmNodeJsEnv()
