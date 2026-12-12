package com.nexustools.knode.bluetooth

/**
 * Scan filter matching discovered [BluetoothDeviceInfo] entries by advertised/known GATT service
 * UUIDs, exact device name, name prefix, and optional manufacturer-specific advertisement data.
 */
data class BluetoothScanFilter(
    val services: List<String> = emptyList(),
    val name: String? = null,
    val namePrefix: String? = null,
    val manufacturerId: Int? = null,
    val manufacturerDataPrefix: ByteArray? = null,
    val manufacturerDataMask: ByteArray? = null
) {
    fun isEmpty(): Boolean =
        services.isEmpty() && name == null && namePrefix == null && manufacturerId == null

    fun matches(device: BluetoothDeviceInfo): Boolean {
        if (isEmpty()) return false

        if (name != null && device.name != name) {
            return false
        }
        if (namePrefix != null) {
            val devName = device.name ?: return false
            if (!devName.startsWith(namePrefix)) return false
        }
        if (services.isNotEmpty()) {
            val deviceServiceUuids = buildSet {
                for (u in device.advertisedServiceUuids) {
                    BluetoothUuidNormalizer.canonicalUuidOrNull(u)?.let(::add)
                }
                for (s in device.services) {
                    BluetoothUuidNormalizer.canonicalUuidOrNull(s.uuid)?.let(::add)
                }
            }
            for (req in services) {
                val canon = BluetoothUuidNormalizer.canonicalUuidOrNull(req) ?: return false
                if (canon !in deviceServiceUuids) return false
            }
        }
        if (manufacturerId != null) {
            val payload = device.manufacturerData[manufacturerId] ?: return false
            val prefix = manufacturerDataPrefix
            if (prefix != null) {
                if (payload.size < prefix.size) return false
                val mask = manufacturerDataMask
                for (i in prefix.indices) {
                    val m = if (mask != null && i < mask.size) (mask[i].toInt() and 0xFF) else 0xFF
                    if (((payload[i].toInt() and m) != (prefix[i].toInt() and m))) return false
                }
            }
        }
        return true
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BluetoothScanFilter) return false
        if (services != other.services) return false
        if (name != other.name) return false
        if (namePrefix != other.namePrefix) return false
        if (manufacturerId != other.manufacturerId) return false
        if (!nullableBytesEqual(manufacturerDataPrefix, other.manufacturerDataPrefix)) return false
        return nullableBytesEqual(manufacturerDataMask, other.manufacturerDataMask)
    }

    override fun hashCode(): Int {
        var result = services.hashCode()
        result = 31 * result + (name?.hashCode() ?: 0)
        result = 31 * result + (namePrefix?.hashCode() ?: 0)
        result = 31 * result + (manufacturerId ?: 0)
        result = 31 * result + (manufacturerDataPrefix?.contentHashCode() ?: 0)
        result = 31 * result + (manufacturerDataMask?.contentHashCode() ?: 0)
        return result
    }

    private fun nullableBytesEqual(a: ByteArray?, b: ByteArray?): Boolean {
        if (a == null && b == null) return true
        if (a == null || b == null) return false
        return a.contentEquals(b)
    }
}
