package com.nexustools.knode.socketio.common

/**
 * Decoded or outbound Socket.IO v4 packet with optional namespace, ack ID, payload data,
 * and binary attachment count/buffers.
 */
data class SioPacket(
    val type: SioPacketType,
    val namespace: String = "/",
    val id: Int? = null,
    val data: Any? = null,
    val attachments: Int = 0,
    val binaryAttachments: List<ByteArray> = emptyList()
) {
    @Suppress("UNCHECKED_CAST")
    fun dataAsList(): List<Any?> = (data as? List<Any?>) ?: emptyList()

    @Suppress("UNCHECKED_CAST")
    fun dataAsMap(): Map<String, Any?> = (data as? Map<String, Any?>) ?: emptyMap()

    fun eventName(): String? = dataAsList().firstOrNull()?.toString()

    fun eventArgs(): List<Any?> {
        val list = dataAsList()
        return if (list.size <= 1) emptyList() else list.subList(1, list.size)
    }
}
