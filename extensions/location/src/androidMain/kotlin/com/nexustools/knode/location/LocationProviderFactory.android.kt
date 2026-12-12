package com.nexustools.knode.location

import com.nexustools.knode.location.android.AndroidLocationProvider

actual object LocationProviderFactory {
    actual fun createDefaultProvider(): LocationProvider = AndroidLocationProvider()
}
