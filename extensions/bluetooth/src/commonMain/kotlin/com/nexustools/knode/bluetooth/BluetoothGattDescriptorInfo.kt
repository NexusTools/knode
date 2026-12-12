package com.nexustools.knode.bluetooth

/**
 * Descriptor metadata and cached value for a GATT characteristic descriptor.
 */
data class BluetoothGattDescriptorInfo(
    val uuid: String,
    val value: ByteArray? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BluetoothGattDescriptorInfo) return false
        if (uuid != other.uuid) return false
        val a = value
        val b = other.value
        if (a == null && b == null) return true
        if (a == null || b == null) return false
        return a.contentEquals(b)
    }

    override fun hashCode(): Int {
        var result = uuid.hashCode()
        result = 31 * result + (value?.contentHashCode() ?: 0)
        return result
    }
}
