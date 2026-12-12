package com.nexustools.knode.daemon

import com.nexustools.knode.codecs.BinaryValue

/**
 * Typed unidirectional local IPC event pushed between a daemon and [DaemonIpcBridge].
 */
data class DaemonIpcEvent(
    val eventName: String,
    val payload: BinaryValue = BinaryValue.Null,
    val timestampMs: Long = 0L
) {
    fun toBinaryValue(): BinaryValue = BinaryValue.ofObject(
        linkedMapOf(
            "eventName" to BinaryValue.ofString(eventName),
            "payload" to payload,
            "timestampMs" to BinaryValue.ofLong(timestampMs)
        )
    )

    companion object {
        fun fromBinaryValue(value: BinaryValue): DaemonIpcEvent? {
            if (!value.isObject && !value.isMap) return null
            val name = value["eventName"]?.asString()?.takeIf { it.isNotBlank() } ?: return null
            val payload = value["payload"] ?: BinaryValue.Null
            val ts = value["timestampMs"]?.asLong(0L) ?: 0L
            return DaemonIpcEvent(eventName = name, payload = payload, timestampMs = ts)
        }
    }
}
