package com.nexustools.knode.webauthn.internal

import com.nexustools.knode.webauthn.WebAuthnBase64Url

/**
 * Builds canonical W3C WebAuthn `clientDataJSON` payloads (`webauthn.create` / `webauthn.get`).
 */
object WebAuthnClientDataBuilder {
    fun buildClientDataJson(
        type: String,
        challenge: ByteArray,
        origin: String?,
        crossOrigin: Boolean = false
    ): ByteArray {
        val resolvedOrigin = origin?.takeIf { it.isNotBlank() } ?: "https://localhost"
        val challengeB64 = WebAuthnBase64Url.encode(challenge)
        val json = buildString {
            append("{\"type\":\"")
            append(escapeJson(type))
            append("\",\"challenge\":\"")
            append(challengeB64)
            append("\",\"origin\":\"")
            append(escapeJson(resolvedOrigin))
            append("\",\"crossOrigin\":")
            append(if (crossOrigin) "true" else "false")
            append('}')
        }
        return json.encodeToByteArray()
    }

    private fun escapeJson(value: String): String = buildString(value.length) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }
}
