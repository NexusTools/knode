package com.nexustools.knode.serial

/**
 * UART framing and baud configuration for opening a serial port.
 */
data class SerialConfig(
    val baudRate: Int = 115200,
    val dataBits: Int = 8,
    val parity: SerialParity = SerialParity.NONE,
    val stopBits: Int = 1
) {
    fun validate() {
        if (baudRate <= 0) {
            throw SerialException(SerialException.TYPE_ERROR, "Invalid serial baudRate: $baudRate.")
        }
        if (dataBits !in 5..8) {
            throw SerialException(SerialException.TYPE_ERROR, "Invalid serial dataBits: $dataBits (expected 5..8).")
        }
        if (stopBits != 1 && stopBits != 2) {
            throw SerialException(SerialException.TYPE_ERROR, "Invalid serial stopBits: $stopBits (expected 1 or 2).")
        }
    }
}
