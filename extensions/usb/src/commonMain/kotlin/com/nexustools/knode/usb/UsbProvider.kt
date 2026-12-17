package com.nexustools.knode.usb

/**
 * Platform backend contract for USB device enumeration, opening/closing, configuration and
 * interface claiming, control/bulk/interrupt transfers, and hotplug connection events.
 */
interface UsbProvider {
    val backendId: String
    val isSupported: Boolean

    suspend fun getDevices(): List<UsbDeviceInfo>

    suspend fun scanDevices(filters: List<UsbDeviceFilter>): List<UsbDeviceInfo>

    suspend fun open(deviceId: String): UsbDeviceInfo

    suspend fun close(deviceId: String)

    suspend fun selectConfiguration(deviceId: String, configurationValue: Int): UsbDeviceInfo

    suspend fun claimInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo

    suspend fun releaseInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo

    suspend fun selectAlternateInterface(
        deviceId: String,
        interfaceNumber: Int,
        alternateSetting: Int
    ): UsbDeviceInfo

    suspend fun controlTransferIn(
        deviceId: String,
        setup: UsbControlTransferParams,
        length: Int
    ): UsbTransferResult

    suspend fun controlTransferOut(
        deviceId: String,
        setup: UsbControlTransferParams,
        data: ByteArray? = null
    ): UsbTransferResult

    suspend fun transferIn(
        deviceId: String,
        endpointNumber: Int,
        length: Int
    ): UsbTransferResult

    suspend fun transferOut(
        deviceId: String,
        endpointNumber: Int,
        data: ByteArray
    ): UsbTransferResult

    suspend fun clearHalt(deviceId: String, direction: String, endpointNumber: Int)

    suspend fun reset(deviceId: String)

    fun setConnectionListener(
        onConnect: ((UsbDeviceInfo) -> Unit)?,
        onDisconnect: ((UsbDeviceInfo) -> Unit)?
    )

    fun dispose()
}

internal expect fun createPlatformUsbProvider(): UsbProvider
