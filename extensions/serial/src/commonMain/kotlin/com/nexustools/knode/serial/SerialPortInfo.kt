package com.nexustools.knode.serial

/**
 * Metadata describing an enumerated OS or USB-CDC serial port.
 */
data class SerialPortInfo(
    val path: String,
    val id: String = path,
    val displayName: String? = null,
    val manufacturer: String? = null,
    val serialNumber: String? = null,
    val vendorId: Int? = null,
    val productId: Int? = null
)
