package com.nexustools.knode.daemon

import com.nexustools.knode.codecs.BinaryValue

/**
 * Typed local IPC request envelope transported over [DaemonIpcBridge].
 */
data class DaemonIpcRequest(
    val id: Long = 0L,
    val op: String,
    val payload: BinaryValue = BinaryValue.Null,
    val headers: Map<String, String> = emptyMap()
) {
    fun toBinaryValue(): BinaryValue = BinaryValue.ofObject(
        linkedMapOf(
            "id" to BinaryValue.ofLong(id),
            "op" to BinaryValue.ofString(op),
            "payload" to payload,
            "headers" to BinaryValue.ofMap(headers.mapValues { BinaryValue.ofString(it.value) })
        )
    )

    companion object {
        fun fromBinaryValue(value: BinaryValue): DaemonIpcRequest? {
            if (!value.isObject && !value.isMap) return null
            val op = value["op"]?.asString()?.takeIf { it.isNotBlank() } ?: return null
            val id = value["id"]?.asLong(0L) ?: 0L
            val payload = value["payload"] ?: BinaryValue.Null
            val headers = value["headers"]?.let { h ->
                if (h.isMap || h.isObject) {
                    h.mapEntries.mapNotNull { (k, v) -> v.asString()?.let { k to it } }.toMap()
                } else {
                    emptyMap()
                }
            } ?: emptyMap()
            return DaemonIpcRequest(id = id, op = op, payload = payload, headers = headers)
        }
    }
}
