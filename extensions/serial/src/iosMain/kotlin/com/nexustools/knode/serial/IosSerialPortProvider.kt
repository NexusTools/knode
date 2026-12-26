package com.nexustools.knode.serial

/**
 * Honest iOS (`iosArm64` & `iosSimulatorArm64`) [SerialPortProvider] reporting `isSupported = false`
 * because iOS does not expose user-space UART or generic USB-CDC serial ports.
 */
internal class IosSerialPortProvider : SerialPortProvider {
    override val backendId: String = "ios-unsupported-serial"
    override val isSupported: Boolean = false

    override suspend fun listPorts(): List<SerialPortInfo> =
        throw SerialUnsupportedException("Serial port enumeration is not supported on iOS.")

    override suspend fun open(pathOrId: String, config: SerialConfig): SerialPortHandle =
        throw SerialUnsupportedException("Serial port access is not supported on iOS.")
}

internal actual fun createPlatformSerialPortProvider(): SerialPortProvider = IosSerialPortProvider()
