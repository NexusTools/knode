package com.nexustools.knode.bluetooth

actual object BluetoothProviderFactory {
    actual fun createProvider(): BluetoothProvider = AndroidBluetoothProvider()
}
