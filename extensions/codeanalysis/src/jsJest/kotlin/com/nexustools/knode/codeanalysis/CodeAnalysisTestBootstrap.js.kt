package com.nexustools.knode.codeanalysis

import com.nexustools.knode.nodejs.KNodeNodeJsRuntime
import com.nexustools.knode.web.KNodeWebRuntime

internal actual object CodeAnalysisTestBootstrap {
    private fun isBrowser(): Boolean =
        js("typeof globalThis.window !== 'undefined' || typeof globalThis.WorkerGlobalScope !== 'undefined'") as Boolean

    actual fun ensureRuntimeInstalled() {
        if (isBrowser()) {
            KNodeWebRuntime.install()
        } else {
            KNodeNodeJsRuntime.install()
        }
    }

    actual fun hasWorkingFileSystem(): Boolean = !isBrowser()
}
