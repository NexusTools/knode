package com.nexustools.knode.bluetooth

internal expect object WebBluetoothInterop {
    fun isSupported(): Boolean

    fun getAvailability(onResult: (Boolean) -> Unit, onError: (String, String) -> Unit)

    fun getDevices(onResult: (String) -> Unit, onError: (String, String) -> Unit)

    fun requestDevice(
        optionsJson: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    )

    fun connect(
        deviceId: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    )

    fun disconnect(deviceId: String)

    fun getPrimaryServices(
        deviceId: String,
        serviceUuid: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    )

    fun getCharacteristics(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    )

    fun readCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    )

    fun writeCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        hexBytes: String,
        withResponse: Boolean,
        onResult: () -> Unit,
        onError: (String, String) -> Unit
    )

    fun readDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    )

    fun writeDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        hexBytes: String,
        onResult: () -> Unit,
        onError: (String, String) -> Unit
    )

    fun startNotifications(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        onValueChanged: (deviceId: String, serviceUuid: String, charUuid: String, hexBytes: String) -> Unit,
        onResult: () -> Unit,
        onError: (String, String) -> Unit
    )

    fun stopNotifications(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        onResult: () -> Unit,
        onError: (String, String) -> Unit
    )

    fun setDisconnectionListener(onDisconnected: ((String) -> Unit)?)
}
