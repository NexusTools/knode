package com.nexustools.knode.conformance

import com.nexustools.knode.desktop.macos.MacosDesktopRuntime

actual object ConformancePlatformSupport {
    actual val isNodeJs: Boolean = false
    actual val isBrowserSandbox: Boolean = false
    actual val isIosSandbox: Boolean = false
    actual val isAndroidHost: Boolean = false

    actual fun installRuntime() {
        MacosDesktopRuntime.install()
        ConformanceModuleRegistrar.registerAllBuiltinProviders()
    }
}
