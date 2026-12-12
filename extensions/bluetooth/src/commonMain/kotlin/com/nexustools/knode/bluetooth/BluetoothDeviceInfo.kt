package com.nexustools.knode.bluetooth

/**
 * Snapshot of a discovered or paired Bluetooth Low Energy / Classic device and its GATT services.
 */
data class BluetoothDeviceInfo(
    val id: String,
    val name: String? = null,
    val address: String? = null,
    val rssi: Int? = null,
    val connected: Boolean = false,
    val paired: Boolean = false,
    val services: List<BluetoothGattServiceInfo> = emptyList(),
    val advertisedServiceUuids: List<String> = emptyList(),
    val manufacturerData: Map<Int, ByteArray> = emptyMap()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BluetoothDeviceInfo) return false
        if (id != other.id) return false
        if (name != other.name) return false
        if (address != other.address) return false
        if (rssi != other.rssi) return false
        if (connected != other.connected) return false
        if (paired != other.paired) return false
        if (services != other.services) return false
        if (advertisedServiceUuids != other.advertisedServiceUuids) return false
        if (manufacturerData.size != other.manufacturerData.size) return false
        for ((key, value) in manufacturerData) {
            val otherValue = other.manufacturerData[key] ?: return false
            if (!value.contentEquals(otherValue)) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + (name?.hashCode() ?: 0)
        result = 31 * result + (address?.hashCode() ?: 0)
        result = 31 * result + (rssi ?: 0)
        result = 31 * result + connected.hashCode()
        result = 31 * result + paired.hashCode()
        result = 31 * result + services.hashCode()
        result = 31 * result + advertisedServiceUuids.hashCode()
        var mHash = 0
        for ((k, v) in manufacturerData) {
            mHash += 31 * k + v.contentHashCode()
        }
        result = 31 * result + mHash
        return result
    }
}
