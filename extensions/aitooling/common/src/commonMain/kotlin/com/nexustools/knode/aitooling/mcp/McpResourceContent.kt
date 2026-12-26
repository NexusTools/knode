package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.codecs.BinaryValue

/**
 * Resource content item returned by `resources/read`.
 */
data class McpResourceContent(
    val uri: String,
    val mimeType: String? = null,
    val text: String? = null,
    val blobBase64: String? = null
) {
    fun toBinaryValue(): BinaryValue {
        val fields = linkedMapOf<String, BinaryValue>(
            "uri" to BinaryValue.ofString(uri)
        )
        mimeType?.let { fields["mimeType"] = BinaryValue.ofString(it) }
        text?.let { fields["text"] = BinaryValue.ofString(it) }
        blobBase64?.let { fields["blob"] = BinaryValue.ofString(it) }
        return BinaryValue.ofObject(fields)
    }

    companion object {
        fun fromBinaryValue(value: BinaryValue): McpResourceContent {
            val uri = value["uri"]?.asString().orEmpty()
            return McpResourceContent(
                uri = uri,
                mimeType = value["mimeType"]?.asString(),
                text = value["text"]?.asString(),
                blobBase64 = value["blob"]?.asString()
            )
        }
    }
}
