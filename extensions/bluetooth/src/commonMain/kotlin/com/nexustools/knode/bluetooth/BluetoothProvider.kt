package com.nexustools.knode.bluetooth

/**
 * Platform backend contract for Bluetooth Low Energy / GATT discovery, connection, service and
 * characteristic enumeration, reads, writes, and notifications.
 */
interface BluetoothProvider {
    val backendId: String
    val isSupported: Boolean
    val supportsGattServer: Boolean
        get() = false

    suspend fun getAvailability(): Boolean

    suspend fun getDevices(): List<BluetoothDeviceInfo>

    suspend fun scanDevices(options: BluetoothRequestOptions): List<BluetoothDeviceInfo>

    suspend fun connect(deviceId: String): BluetoothDeviceInfo

    suspend fun disconnect(deviceId: String)

    suspend fun getPrimaryServices(
        deviceId: String,
        serviceUuid: String? = null
    ): List<BluetoothGattServiceInfo>

    suspend fun getCharacteristics(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String? = null
    ): List<BluetoothGattCharacteristicInfo>

    suspend fun readCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String
    ): ByteArray

    suspend fun writeCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        value: ByteArray,
        withResponse: Boolean = true
    )

    suspend fun readDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String
    ): ByteArray

    suspend fun writeDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        value: ByteArray
    )

    suspend fun startNotifications(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String
    )

    suspend fun stopNotifications(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String
    )

    fun setCharacteristicNotificationListener(
        listener: ((deviceId: String, serviceUuid: String, characteristicUuid: String, value: ByteArray) -> Unit)?
    )

    fun setDisconnectionListener(listener: ((deviceId: String) -> Unit)?)

    fun dispose()
}

internal expect fun createPlatformBluetoothProvider(): BluetoothProvider
