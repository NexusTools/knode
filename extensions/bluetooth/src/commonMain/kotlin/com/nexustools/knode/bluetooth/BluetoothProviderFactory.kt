package com.nexustools.knode.bluetooth

/**
 * Platform factory creating the native [BluetoothProvider] for the active KNode target.
 */
expect object BluetoothProviderFactory {
    fun createProvider(): BluetoothProvider
}
