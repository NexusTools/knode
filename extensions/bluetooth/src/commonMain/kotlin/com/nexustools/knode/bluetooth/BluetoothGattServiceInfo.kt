package com.nexustools.knode.bluetooth

/**
 * Primary or included GATT service descriptor and its characteristics.
 */
data class BluetoothGattServiceInfo(
    val uuid: String,
    val isPrimary: Boolean = true,
    val characteristics: List<BluetoothGattCharacteristicInfo> = emptyList(),
    val includedServices: List<BluetoothGattServiceInfo> = emptyList()
)
