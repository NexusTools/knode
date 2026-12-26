package com.nexustools.knode.serial

/**
 * Platform backend contract for serial port discovery and opening.
 */
interface SerialPortProvider {
    val backendId: String
    val isSupported: Boolean

    suspend fun listPorts(): List<SerialPortInfo>

    suspend fun open(pathOrId: String, config: SerialConfig): SerialPortHandle

    fun dispose() {}
}

internal expect fun createPlatformSerialPortProvider(): SerialPortProvider
