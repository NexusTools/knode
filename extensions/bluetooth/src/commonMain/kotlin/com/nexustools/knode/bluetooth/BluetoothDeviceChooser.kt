package com.nexustools.knode.bluetooth

/**
 * Interactive or test-injected device picker invoked by [BluetoothManager.requestDevice] to select
 * a single device from matching scan candidates (returning `null` on user cancellation).
 */
fun interface BluetoothDeviceChooser {
    suspend fun choose(
        candidates: List<BluetoothDeviceInfo>,
        options: BluetoothRequestOptions
    ): BluetoothDeviceInfo?
}
