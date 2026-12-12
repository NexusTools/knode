package com.nexustools.knode.location

import com.nexustools.knode.location.macos.MacosLocationProvider

actual object LocationProviderFactory {
    actual fun createDefaultProvider(): LocationProvider = MacosLocationProvider()
}
