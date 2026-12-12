package com.nexustools.knode.bluetooth

/**
 * GATT characteristic capability flags corresponding to W3C `BluetoothCharacteristicProperties`.
 */
data class BluetoothCharacteristicProperties(
    val broadcast: Boolean = false,
    val read: Boolean = false,
    val writeWithoutResponse: Boolean = false,
    val write: Boolean = false,
    val notify: Boolean = false,
    val indicate: Boolean = false,
    val authenticatedSignedWrites: Boolean = false,
    val reliableWrite: Boolean = false,
    val writableAuxiliaries: Boolean = false
)
