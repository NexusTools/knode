package com.nexustools.knode.opc

import com.nexustools.knode.nodejs.KNodeNodeJsRuntime
import com.nexustools.knode.web.KNodeWebRuntime

private fun isNodeJsEnv(): Boolean =
    js("typeof process !== 'undefined' && process != null && process.versions != null && process.versions.node != null") as Boolean

internal actual fun ensureOpcTestPlatformInstalled() {
    if (isNodeJsEnv()) {
        KNodeNodeJsRuntime.install()
    } else {
        KNodeWebRuntime.install()
    }
}

internal actual fun isBrowserTestEnvironment(): Boolean = !isNodeJsEnv()
