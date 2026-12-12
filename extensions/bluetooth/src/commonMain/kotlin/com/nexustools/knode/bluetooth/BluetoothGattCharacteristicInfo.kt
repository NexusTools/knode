package com.nexustools.knode.bluetooth

/**
 * GATT characteristic descriptor, capability properties, cached value, and child descriptors.
 */
data class BluetoothGattCharacteristicInfo(
    val uuid: String,
    val serviceUuid: String,
    val properties: BluetoothCharacteristicProperties = BluetoothCharacteristicProperties(),
    val value: ByteArray? = null,
    val descriptors: List<BluetoothGattDescriptorInfo> = emptyList()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BluetoothGattCharacteristicInfo) return false
        if (uuid != other.uuid) return false
        if (serviceUuid != other.serviceUuid) return false
        if (properties != other.properties) return false
        val a = value
        val b = other.value
        if ((a == null) != (b == null)) return false
        if (a != null && b != null && !a.contentEquals(b)) return false
        return descriptors == other.descriptors
    }

    override fun hashCode(): Int {
        var result = uuid.hashCode()
        result = 31 * result + serviceUuid.hashCode()
        result = 31 * result + properties.hashCode()
        result = 31 * result + (value?.contentHashCode() ?: 0)
        result = 31 * result + descriptors.hashCode()
        return result
    }
}
