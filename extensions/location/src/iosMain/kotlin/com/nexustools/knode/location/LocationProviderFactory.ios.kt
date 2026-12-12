package com.nexustools.knode.location

import com.nexustools.knode.location.ios.IosLocationProvider

actual object LocationProviderFactory {
    actual fun createDefaultProvider(): LocationProvider = IosLocationProvider()
}
