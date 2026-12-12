package com.nexustools.knode.usb

/**
 * Filter criteria matching [UsbDeviceInfo] entries by vendorId, productId, USB class/subclass/
 * protocol codes, or serial number.
 */
data class UsbDeviceFilter(
    val vendorId: Int? = null,
    val productId: Int? = null,
    val classCode: Int? = null,
    val subclassCode: Int? = null,
    val protocolCode: Int? = null,
    val serialNumber: String? = null
) {
    fun matches(device: UsbDeviceInfo): Boolean {
        if (vendorId != null && device.vendorId != vendorId) return false
        if (productId != null && device.productId != productId) return false
        if (serialNumber != null && device.serialNumber != serialNumber) return false

        if (classCode != null || subclassCode != null || protocolCode != null) {
            val deviceLevelMatch =
                (classCode == null || device.deviceClass == classCode) &&
                    (subclassCode == null || device.deviceSubclass == subclassCode) &&
                    (protocolCode == null || device.deviceProtocol == protocolCode)
            val interfaceLevelMatch = device.configurations.any { cfg ->
                cfg.interfaces.any { iface ->
                    iface.alternates.any { alt ->
                        (classCode == null || alt.interfaceClass == classCode) &&
                            (subclassCode == null || alt.interfaceSubclass == subclassCode) &&
                            (protocolCode == null || alt.interfaceProtocol == protocolCode)
                    }
                }
            }
            if (!deviceLevelMatch && !interfaceLevelMatch) return false
        }
        return true
    }
}
