package com.nexustools.knode.conformance

import com.nexustools.knode.mobile.ios.KNodeIosRuntime

actual object ConformancePlatformSupport {
    actual val isNodeJs: Boolean = false
    actual val isBrowserSandbox: Boolean = false
    actual val isIosSandbox: Boolean = true
    actual val isAndroidHost: Boolean = false

    actual fun installRuntime() {
        KNodeIosRuntime.install()
        ConformanceModuleRegistrar.registerAllBuiltinProviders()
    }
}
