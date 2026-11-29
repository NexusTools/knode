package com.nexustools.knode.socketio.client

import com.nexustools.knode.socketio.common.EioPacket

internal interface EngineIoTransportCallbacks {
    fun onPacket(packet: EioPacket)
    fun onDrain()
    fun onError(error: Throwable)
    fun onClose(reason: String, cause: Throwable? = null)
}

internal interface EngineIoTransport {
    val name: String
    val writable: Boolean

    fun open()
    fun send(packets: List<EioPacket>)
    fun pause(onPaused: () -> Unit)
    fun close()
}
