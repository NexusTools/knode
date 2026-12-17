package com.nexustools.knode.usb

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException

/**
 * Honest iOS (`iosArm64` & `iosSimulatorArm64`) [UsbProvider] reporting `isSupported = false`
 * because iOS does not expose generic user-space USB host device enumeration/transfers.
 */
internal class IosUsbProvider : UsbProvider {
    override val backendId: String = "ios-unsupported-usb"
    override val isSupported: Boolean = false

    override suspend fun getDevices(): List<UsbDeviceInfo> = emptyList()

    override suspend fun scanDevices(filters: List<UsbDeviceFilter>): List<UsbDeviceInfo> =
        throw unsupported()

    override suspend fun open(deviceId: String): UsbDeviceInfo = throw unsupported()

    override suspend fun close(deviceId: String) = throw unsupported()

    override suspend fun selectConfiguration(deviceId: String, configurationValue: Int): UsbDeviceInfo =
        throw unsupported()

    override suspend fun claimInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo =
        throw unsupported()

    override suspend fun releaseInterface(deviceId: String, interfaceNumber: Int): UsbDeviceInfo =
        throw unsupported()

    override suspend fun selectAlternateInterface(
        deviceId: String,
        interfaceNumber: Int,
        alternateSetting: Int
    ): UsbDeviceInfo = throw unsupported()

    override suspend fun controlTransferIn(
        deviceId: String,
        setup: UsbControlTransferParams,
        length: Int
    ): UsbTransferResult = throw unsupported()

    override suspend fun controlTransferOut(
        deviceId: String,
        setup: UsbControlTransferParams,
        data: ByteArray?
    ): UsbTransferResult = throw unsupported()

    override suspend fun transferIn(deviceId: String, endpointNumber: Int, length: Int): UsbTransferResult =
        throw unsupported()

    override suspend fun transferOut(deviceId: String, endpointNumber: Int, data: ByteArray): UsbTransferResult =
        throw unsupported()

    override suspend fun clearHalt(deviceId: String, direction: String, endpointNumber: Int) =
        throw unsupported()

    override suspend fun reset(deviceId: String) = throw unsupported()

    override fun setConnectionListener(
        onConnect: ((UsbDeviceInfo) -> Unit)?,
        onDisconnect: ((UsbDeviceInfo) -> Unit)?
    ) {}

    override fun dispose() {}

    private fun unsupported(): KNodeUnsupportedCapabilityException = UsbUnsupportedException(
        "Generic USB host access is not supported on iOS."
    )
}

internal actual fun createPlatformUsbProvider(): UsbProvider = IosUsbProvider()
