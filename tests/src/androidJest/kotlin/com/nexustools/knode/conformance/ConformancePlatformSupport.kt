package com.nexustools.knode.conformance

import com.nexustools.knode.jvm.KNodeJvmRuntime

actual object ConformancePlatformSupport {
    actual val isNodeJs: Boolean = false
    actual val isBrowserSandbox: Boolean = false
    actual val isIosSandbox: Boolean = false
    actual val isAndroidHost: Boolean = true

    actual fun installRuntime() {
        KNodeJvmRuntime.install()
        ConformanceModuleRegistrar.registerAllBuiltinProviders()
    }
}
