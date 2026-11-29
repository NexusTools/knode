package com.nexustools.knode.ipc

import com.nexustools.knode.codecs.BinaryCodec
import com.nexustools.knode.codecs.BinaryCodecRegistry
import com.nexustools.knode.codecs.BinaryJson
import com.nexustools.knode.codecs.BinarySerializable
import com.nexustools.knode.codecs.BinaryValue

/**
 * Structured cross-process IPC packet encoded via [BinaryJson] (`TYPE_OBJECT`) and preserving
 * arbitrary [BinaryValue] payloads (including `BinaryValue.ofBytes(...)`).
 */
@BinarySerializable
data class IpcPacket(
    val id: Long = 0L,
    val type: String,
    val channel: String = "",
    val payload: BinaryValue = BinaryValue.Null,
    val replyToId: Long? = null,
    val error: String? = null,
    val headers: Map<String, String> = emptyMap(),
) {
    fun toBinaryValue(): BinaryValue {
        val fields = LinkedHashMap<String, BinaryValue>(7)
        fields[FIELD_ID] = BinaryValue.ofInt64(id)
        fields[FIELD_TYPE] = BinaryValue.ofString(type)
        fields[FIELD_CHANNEL] = BinaryValue.ofString(channel)
        fields[FIELD_PAYLOAD] = payload
        fields[FIELD_REPLY_TO_ID] = replyToId?.let { BinaryValue.ofInt64(it) } ?: BinaryValue.Null
        fields[FIELD_ERROR] = error?.let { BinaryValue.ofString(it) } ?: BinaryValue.Null
        val headerElements = LinkedHashMap<String, BinaryValue>(headers.size)
        for ((k, v) in headers) {
            headerElements[k] = BinaryValue.ofString(v)
        }
        fields[FIELD_HEADERS] = BinaryValue.ofMap(headerElements)
        return BinaryValue.ofObject(fields)
    }

    fun toBinaryJsonBytes(): ByteArray =
        BinaryJson.encodeValue(toBinaryValue())

    companion object {
        private const val FIELD_ID = "id"
        private const val FIELD_TYPE = "type"
        private const val FIELD_CHANNEL = "channel"
        private const val FIELD_PAYLOAD = "payload"
        private const val FIELD_REPLY_TO_ID = "replyToId"
        private const val FIELD_ERROR = "error"
        private const val FIELD_HEADERS = "headers"

        val CODEC: BinaryCodec<IpcPacket> = object : BinaryCodec<IpcPacket> {
            override fun encode(value: IpcPacket): BinaryValue = value.toBinaryValue()

            override fun decode(value: BinaryValue): IpcPacket =
                fromBinaryValue(value)
                    ?: throw IpcException("Invalid BinaryValue for IpcPacket (kind=${value.kind}).")
        }

        init {
            BinaryCodecRegistry.register(IpcPacket::class, CODEC)
        }

        fun fromBinaryValue(value: BinaryValue): IpcPacket? {
            if (!value.isObject && !value.isMap) return null
            val typeElem = value[FIELD_TYPE] ?: return null
            if (!typeElem.isString) return null
            val type = typeElem.stringValue ?: return null

            val id = value[FIELD_ID]?.asLong(0L) ?: 0L
            val channel = value[FIELD_CHANNEL]?.asString("") ?: ""
            val payload = value[FIELD_PAYLOAD] ?: BinaryValue.Null
            val replyToId = value[FIELD_REPLY_TO_ID]?.let { elem ->
                if (elem.isNull || !elem.isNumber) null else elem.asLong()
            }
            val error = value[FIELD_ERROR]?.let { elem ->
                if (elem.isNull) null else elem.asString()
            }
            val headersElem = value[FIELD_HEADERS]
            val headers = if (headersElem != null && (headersElem.isMap || headersElem.isObject)) {
                val decoded = LinkedHashMap<String, String>(headersElem.mapEntries.size)
                for ((k, v) in headersElem.mapEntries) {
                    val valueStr = v.asString()
                    if (valueStr != null) {
                        decoded[k] = valueStr
                    }
                }
                decoded
            } else {
                emptyMap()
            }
            return IpcPacket(
                id = id,
                type = type,
                channel = channel,
                payload = payload,
                replyToId = replyToId,
                error = error,
                headers = headers
            )
        }

        fun fromBinaryJsonBytes(bytes: ByteArray): IpcPacket? {
            val bv = BinaryJson.decodeValueOrNull(bytes) ?: return null
            return fromBinaryValue(bv)
        }
    }
}
