package com.nexustools.knode.location

import com.nexustools.knode.location.mingw.WindowsLocationProvider

actual object LocationProviderFactory {
    actual fun createDefaultProvider(): LocationProvider = WindowsLocationProvider()
}
