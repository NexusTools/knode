package com.nexustools.knode.conformance

import com.nexustools.knode.nodejs.KNodeNodeJsRuntime
import com.nexustools.knode.web.KNodeWebRuntime

actual object ConformancePlatformSupport {
    private fun detectNodeJs(): Boolean =
        js("typeof process !== 'undefined' && process != null && process.versions != null && process.versions.node != null") as Boolean

    actual val isNodeJs: Boolean
        get() = detectNodeJs()

    actual val isBrowserSandbox: Boolean
        get() = !detectNodeJs()

    actual val isIosSandbox: Boolean = false
    actual val isAndroidHost: Boolean = false

    actual fun installRuntime() {
        if (detectNodeJs()) {
            KNodeNodeJsRuntime.install()
        } else {
            KNodeWebRuntime.install()
        }
    }
}
