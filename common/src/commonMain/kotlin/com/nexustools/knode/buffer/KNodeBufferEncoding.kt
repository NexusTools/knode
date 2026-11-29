package com.nexustools.knode.buffer

import com.nexustools.knode.exception.KNodeException

/**
 * Supported character and binary text encodings for [KNodeBuffer].
 */
enum class KNodeBufferEncoding(val canonicalName: String) {
    UTF8("utf8"),
    ASCII("ascii"),
    LATIN1("latin1"),
    UTF16LE("utf16le"),
    HEX("hex"),
    BASE64("base64"),
    BASE64URL("base64url");

    companion object {
        fun parseOrNull(encoding: String): KNodeBufferEncoding? = when (encoding.trim().lowercase()) {
            "utf8", "utf-8" -> UTF8
            "ascii" -> ASCII
            "latin1", "binary" -> LATIN1
            "utf16le", "utf-16le", "ucs2", "ucs-2" -> UTF16LE
            "hex" -> HEX
            "base64" -> BASE64
            "base64url" -> BASE64URL
            else -> null
        }

        fun parse(encoding: String): KNodeBufferEncoding =
            parseOrNull(encoding)
                ?: throw KNodeException(
                    message = "Unknown encoding: $encoding",
                    code = "ERR_UNKNOWN_ENCODING"
                )
    }
}
