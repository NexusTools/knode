package com.nexustools.knode.location

import com.nexustools.knode.location.linux.LinuxLocationProvider

actual object LocationProviderFactory {
    actual fun createDefaultProvider(): LocationProvider = LinuxLocationProvider()
}
