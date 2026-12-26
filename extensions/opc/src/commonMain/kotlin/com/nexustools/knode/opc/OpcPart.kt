package com.nexustools.knode.opc

import com.nexustools.knode.codecs.BinaryJson
import com.nexustools.knode.codecs.BinaryValue

/**
 * Named ECMA-376 OPC package part carrying a validated [OpcPartUri], [contentType], and byte payload.
 */
class OpcPart(
    val uri: OpcPartUri,
    val contentType: String,
    bytes: ByteArray
) {
    private val payload: ByteArray = bytes.copyOf()

    val bytes: ByteArray
        get() = payload.copyOf()

    val size: Int
        get() = payload.size

    fun asText(): String = payload.decodeToString()

    fun asXml(): OpcXmlDocument = OpcXmlCodec.parse(asText())

    fun asBinaryValue(): BinaryValue =
        BinaryJson.decodeAnyOrNull(payload) ?: BinaryJson.decodeValue(payload)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OpcPart) return false
        return uri == other.uri &&
            contentType == other.contentType &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = uri.hashCode()
        result = 31 * result + contentType.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }
}
