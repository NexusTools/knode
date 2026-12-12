package com.nexustools.knode.daemon

import com.nexustools.knode.codecs.BinaryValue

/**
 * Typed local IPC response envelope returned by [DaemonIpcBridge].
 */
data class DaemonIpcResponse(
    val replyToId: Long = 0L,
    val ok: Boolean = true,
    val payload: BinaryValue = BinaryValue.Null,
    val error: String? = null
) {
    fun toBinaryValue(): BinaryValue = BinaryValue.ofObject(
        linkedMapOf(
            "replyToId" to BinaryValue.ofLong(replyToId),
            "ok" to BinaryValue.ofBoolean(ok),
            "payload" to payload,
            "error" to (error?.let { BinaryValue.ofString(it) } ?: BinaryValue.Null)
        )
    )

    companion object {
        fun ok(replyToId: Long = 0L, payload: BinaryValue = BinaryValue.Null): DaemonIpcResponse =
            DaemonIpcResponse(replyToId = replyToId, ok = true, payload = payload, error = null)

        fun error(replyToId: Long = 0L, message: String): DaemonIpcResponse =
            DaemonIpcResponse(replyToId = replyToId, ok = false, payload = BinaryValue.Null, error = message)

        fun fromBinaryValue(value: BinaryValue): DaemonIpcResponse? {
            if (!value.isObject && !value.isMap) return null
            val replyToId = value["replyToId"]?.asLong(0L) ?: 0L
            val ok = value["ok"]?.asBoolean(true) ?: true
            val payload = value["payload"] ?: BinaryValue.Null
            val err = value["error"]?.let { if (it.isNull) null else it.asString() }
            return DaemonIpcResponse(replyToId = replyToId, ok = ok, payload = payload, error = err)
        }
    }
}
