package com.nexustools.knode.usb

/**
 * Platform factory creating the native [UsbProvider] for the active KNode target.
 */
expect object UsbProviderFactory {
    fun createProvider(): UsbProvider
}
