package com.nexustools.knode.bluetooth

/**
 * Internal marker implemented by providers whose platform discovery call already executes a
 * native OS/browser interactive chooser (for example Web Bluetooth `navigator.bluetooth.requestDevice`).
 */
internal interface BluetoothNativeChooserProvider {
    fun nativeChooser(): BluetoothDeviceChooser
}
