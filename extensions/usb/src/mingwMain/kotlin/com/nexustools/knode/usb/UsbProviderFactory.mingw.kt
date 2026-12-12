package com.nexustools.knode.usb

actual object UsbProviderFactory {
    actual fun createProvider(): UsbProvider = WindowsUsbProvider()
}
