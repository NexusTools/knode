package com.nexustools.knode.serial

internal expect object WebSerialInterop {
    fun isSupported(): Boolean

    fun listPorts(onResult: (String) -> Unit, onError: (String, String) -> Unit)

    fun openPort(
        portId: String,
        baudRate: Int,
        dataBits: Int,
        parity: String,
        stopBits: Int,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    )

    fun readPort(
        portId: String,
        maxBytes: Int,
        onResultHex: (String) -> Unit,
        onError: (String, String) -> Unit
    )

    fun writePort(
        portId: String,
        hexBytes: String,
        onResultCount: (Int) -> Unit,
        onError: (String, String) -> Unit
    )

    fun setSignals(
        portId: String,
        dtr: Boolean?,
        rts: Boolean?,
        onResult: () -> Unit,
        onError: (String, String) -> Unit
    )

    fun closePort(
        portId: String,
        onResult: () -> Unit,
        onError: (String, String) -> Unit
    )
}
