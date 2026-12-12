package com.nexustools.knode.bluetooth

/**
 * Canonicalizes Bluetooth SIG short names, 16-bit/32-bit hex numbers, and 128-bit UUID strings
 * into lowercase 128-bit UUID strings (`0000xxxx-0000-1000-8000-00805f9b34fb`).
 */
internal object BluetoothUuidNormalizer {
    private const val BASE_UUID_SUFFIX: String = "-0000-1000-8000-00805f9b34fb"

    private val knownServices: Map<String, Int> = mapOf(
        "generic_access" to 0x1800,
        "generic_attribute" to 0x1801,
        "immediate_alert" to 0x1802,
        "link_loss" to 0x1803,
        "tx_power" to 0x1804,
        "current_time" to 0x1805,
        "health_thermometer" to 0x1809,
        "device_information" to 0x180A,
        "heart_rate" to 0x180D,
        "battery_service" to 0x180F,
        "human_interface_device" to 0x1812,
        "environmental_sensing" to 0x181A,
        "pulse_oximeter" to 0x1822,
        "cycling_speed_and_cadence" to 0x1816,
        "running_speed_and_cadence" to 0x1814
    )

    private val knownCharacteristics: Map<String, Int> = mapOf(
        "device_name" to 0x2A00,
        "appearance" to 0x2A01,
        "battery_level" to 0x2A19,
        "temperature_measurement" to 0x2A1C,
        "manufacturer_name_string" to 0x2A29,
        "model_number_string" to 0x2A24,
        "serial_number_string" to 0x2A25,
        "firmware_revision_string" to 0x2A26,
        "heart_rate_measurement" to 0x2A37,
        "body_sensor_location" to 0x2A38,
        "heart_rate_control_point" to 0x2A39
    )

    private val knownDescriptors: Map<String, Int> = mapOf(
        "gatt.characteristic_extended_properties" to 0x2900,
        "gatt.characteristic_user_description" to 0x2901,
        "gatt.client_characteristic_configuration" to 0x2902,
        "gatt.server_characteristic_configuration" to 0x2903,
        "gatt.characteristic_presentation_format" to 0x2904,
        "gatt.characteristic_aggregate_format" to 0x2905
    )

    fun canonicalUuid(raw: String): String {
        val trimmed = raw.trim().lowercase()
        if (trimmed.isEmpty()) {
            throw BluetoothException(BluetoothException.TYPE_ERROR, "Bluetooth UUID must not be blank.")
        }
        knownServices[trimmed]?.let { return fromShortInt(it) }
        knownCharacteristics[trimmed]?.let { return fromShortInt(it) }
        knownDescriptors[trimmed]?.let { return fromShortInt(it) }

        val hexCandidate = if (trimmed.startsWith("0x")) trimmed.substring(2) else trimmed
        if (hexCandidate.length in 1..8 && hexCandidate.all { it in '0'..'9' || it in 'a'..'f' }) {
            val padded = hexCandidate.padStart(8, '0')
            return "$padded$BASE_UUID_SUFFIX"
        }
        if (isValidUuid128(trimmed)) {
            return trimmed
        }
        throw BluetoothException(BluetoothException.TYPE_ERROR, "Invalid Bluetooth UUID: '$raw'.")
    }

    fun canonicalUuidOrNull(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return try {
            canonicalUuid(raw)
        } catch (_: Throwable) {
            null
        }
    }

    fun fromShortInt(alias: Int): String {
        val hex = alias.toLong().and(0xFFFFFFFFL).toString(16).padStart(8, '0')
        return "$hex$BASE_UUID_SUFFIX"
    }

    private fun isValidUuid128(value: String): Boolean {
        if (value.length != 36) return false
        for (i in value.indices) {
            val c = value[i]
            if (i == 8 || i == 13 || i == 18 || i == 23) {
                if (c != '-') return false
            } else if (c !in '0'..'9' && c !in 'a'..'f') {
                return false
            }
        }
        return true
    }
}
