package com.nexustools.knode.webauthn

/**
 * Strict RFC 4648 §5 unpadded `base64url` encoder and decoder shared across WebAuthn backends
 * and WebView IPC bridges.
 */
object WebAuthnBase64Url {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private val DECODE_TABLE = IntArray(256) { -1 }.apply {
        for (i in ALPHABET.indices) {
            this[ALPHABET[i].code] = i
        }
        this['+'.code] = 62
        this['/'.code] = 63
    }

    fun encode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val sb = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val hasB1 = i + 1 < bytes.size
            val hasB2 = i + 2 < bytes.size
            val b1 = if (hasB1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) bytes[i + 2].toInt() and 0xFF else 0

            sb.append(ALPHABET[b0 ushr 2])
            sb.append(ALPHABET[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            if (hasB1) {
                sb.append(ALPHABET[((b1 and 0x0F) shl 2) or (b2 ushr 6)])
            }
            if (hasB2) {
                sb.append(ALPHABET[b2 and 0x3F])
            }
            i += 3
        }
        return sb.toString()
    }

    fun decode(encoded: String): ByteArray =
        decodeOrNull(encoded) ?: throw IllegalArgumentException("Invalid base64url string.")

    fun decodeOrNull(encoded: String): ByteArray? {
        val trimmed = encoded.trim().trimEnd('=')
        if (trimmed.isEmpty()) return ByteArray(0)
        val mod = trimmed.length % 4
        if (mod == 1) return null
        val outLen = (trimmed.length * 3) / 4
        val out = ByteArray(outLen)
        var outIdx = 0
        var i = 0
        while (i < trimmed.length) {
            val c0 = charCode(trimmed[i]) ?: return null
            val c1 = charCode(trimmed[i + 1]) ?: return null
            val c2 = if (i + 2 < trimmed.length) (charCode(trimmed[i + 2]) ?: return null) else -1
            val c3 = if (i + 3 < trimmed.length) (charCode(trimmed[i + 3]) ?: return null) else -1

            out[outIdx++] = ((c0 shl 2) or (c1 ushr 4)).toByte()
            if (c2 >= 0) {
                out[outIdx++] = (((c1 and 0x0F) shl 4) or (c2 ushr 2)).toByte()
            }
            if (c3 >= 0) {
                out[outIdx++] = (((c2 and 0x03) shl 6) or c3).toByte()
            }
            i += 4
        }
        return if (outIdx == outLen) out else out.copyOf(outIdx)
    }

    private fun charCode(ch: Char): Int? {
        val code = ch.code
        if (code >= DECODE_TABLE.size) return null
        val v = DECODE_TABLE[code]
        return if (v >= 0) v else null
    }
}
