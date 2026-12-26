package com.nexustools.knode.aitooling

import com.nexustools.knode.nodejs.KNodeNodeJsRuntime
import com.nexustools.knode.web.KNodeWebRuntime

private fun isNodeJsEnv(): Boolean =
    js("typeof process !== 'undefined' && process != null && process.versions != null && process.versions.node != null") as Boolean

internal actual fun ensureAiToolingTestPlatformInstalled() {
    if (isNodeJsEnv()) {
        KNodeNodeJsRuntime.install()
    } else {
        KNodeWebRuntime.install()
    }
}
