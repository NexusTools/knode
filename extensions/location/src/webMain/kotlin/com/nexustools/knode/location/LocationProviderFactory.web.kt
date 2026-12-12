package com.nexustools.knode.location

import com.nexustools.knode.location.web.WebLocationProvider

actual object LocationProviderFactory {
    actual fun createDefaultProvider(): LocationProvider = WebLocationProvider()
}
