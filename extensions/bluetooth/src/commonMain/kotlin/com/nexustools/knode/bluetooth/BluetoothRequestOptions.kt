package com.nexustools.knode.bluetooth

/**
 * Request options passed to [BluetoothManager.requestDevice] following W3C Web Bluetooth
 * `RequestDeviceOptions` validation rules.
 */
data class BluetoothRequestOptions(
    val filters: List<BluetoothScanFilter> = emptyList(),
    val optionalServices: List<String> = emptyList(),
    val acceptAllDevices: Boolean = false
) {
    fun validate() {
        if (acceptAllDevices && filters.isNotEmpty()) {
            throw BluetoothException(
                BluetoothException.TYPE_ERROR,
                "BluetoothRequestOptions cannot specify both acceptAllDevices=true and filters."
            )
        }
        if (!acceptAllDevices && filters.isEmpty()) {
            throw BluetoothException(
                BluetoothException.TYPE_ERROR,
                "BluetoothRequestOptions must specify non-empty filters or acceptAllDevices=true."
            )
        }
        if (filters.any { it.isEmpty() }) {
            throw BluetoothException(
                BluetoothException.TYPE_ERROR,
                "Every BluetoothScanFilter must contain at least one filter criterion."
            )
        }
        for (filter in filters) {
            for (svc in filter.services) {
                BluetoothUuidNormalizer.canonicalUuid(svc)
            }
        }
        for (optSvc in optionalServices) {
            BluetoothUuidNormalizer.canonicalUuid(optSvc)
        }
    }

    fun matches(device: BluetoothDeviceInfo): Boolean {
        if (acceptAllDevices) return true
        return filters.any { it.matches(device) }
    }
}
