package com.nexustools.knode.usb

internal expect object WebUsbInterop {
    fun isSupported(): Boolean

    fun getDevices(onResult: (String) -> Unit, onError: (String, String) -> Unit)

    fun requestDevice(filtersJson: String, onResult: (String) -> Unit, onError: (String, String) -> Unit)

    fun open(deviceId: String, onResult: (String) -> Unit, onError: (String, String) -> Unit)

    fun close(deviceId: String, onResult: () -> Unit, onError: (String, String) -> Unit)

    fun selectConfiguration(
        deviceId: String,
        configurationValue: Int,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    )

    fun claimInterface(
        deviceId: String,
        interfaceNumber: Int,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    )

    fun releaseInterface(
        deviceId: String,
        interfaceNumber: Int,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    )

    fun selectAlternateInterface(
        deviceId: String,
        interfaceNumber: Int,
        alternateSetting: Int,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    )

    fun controlTransferIn(
        deviceId: String,
        requestType: String,
        recipient: String,
        request: Int,
        value: Int,
        index: Int,
        length: Int,
        onResult: (status: String, hexData: String) -> Unit,
        onError: (String, String) -> Unit
    )

    fun controlTransferOut(
        deviceId: String,
        requestType: String,
        recipient: String,
        request: Int,
        value: Int,
        index: Int,
        hexData: String,
        onResult: (status: String, bytesWritten: Int) -> Unit,
        onError: (String, String) -> Unit
    )

    fun transferIn(
        deviceId: String,
        endpointNumber: Int,
        length: Int,
        onResult: (status: String, hexData: String) -> Unit,
        onError: (String, String) -> Unit
    )

    fun transferOut(
        deviceId: String,
        endpointNumber: Int,
        hexData: String,
        onResult: (status: String, bytesWritten: Int) -> Unit,
        onError: (String, String) -> Unit
    )

    fun clearHalt(
        deviceId: String,
        direction: String,
        endpointNumber: Int,
        onResult: () -> Unit,
        onError: (String, String) -> Unit
    )

    fun reset(deviceId: String, onResult: () -> Unit, onError: (String, String) -> Unit)

    fun setConnectionListeners(onConnect: ((String) -> Unit)?, onDisconnect: ((String) -> Unit)?)
}
