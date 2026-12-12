package com.nexustools.knode.location

import com.nexustools.knode.location.jvm.JvmLocationProvider

actual object LocationProviderFactory {
    actual fun createDefaultProvider(): LocationProvider = JvmLocationProvider()
}
