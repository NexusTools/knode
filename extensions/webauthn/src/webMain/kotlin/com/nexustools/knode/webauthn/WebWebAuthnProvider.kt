package com.nexustools.knode.webauthn

import com.nexustools.knode.webauthn.web.WebWebAuthnInterop

import com.nexustools.knode.webauthn.WebAuthnAssertionResponse
import com.nexustools.knode.webauthn.WebAuthnAttestationResponse
import com.nexustools.knode.webauthn.WebAuthnBase64Url
import com.nexustools.knode.webauthn.WebAuthnCreateOptions
import com.nexustools.knode.webauthn.WebAuthnCredential
import com.nexustools.knode.webauthn.WebAuthnGetOptions
import com.nexustools.knode.webauthn.WebAuthnProvider
import com.nexustools.knode.webauthn.WebAuthnUnsupportedException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Browser (`jsMain` & `wasmJsMain`) [WebAuthnProvider] delegating to `navigator.credentials` and
 * `window.PublicKeyCredential`.
 */
internal class WebWebAuthnProvider : WebAuthnProvider {
    override val backendId: String = "web-browser-webauthn"

    override val isSupported: Boolean
        get() = WebWebAuthnInterop.isSupported()

    override suspend fun isUserVerifyingPlatformAuthenticatorAvailable(): Boolean {
        if (!isSupported) return false
        return suspendCancellableCoroutine { cont ->
            WebWebAuthnInterop.isUserVerifyingPlatformAuthenticatorAvailable { avail ->
                if (cont.isActive) cont.resume(avail)
            }
        }
    }

    override suspend fun isConditionalMediationAvailable(): Boolean {
        if (!isSupported) return false
        return suspendCancellableCoroutine { cont ->
            WebWebAuthnInterop.isConditionalMediationAvailable { avail ->
                if (cont.isActive) cont.resume(avail)
            }
        }
    }

    override suspend fun create(options: WebAuthnCreateOptions): WebAuthnCredential {
        if (!isSupported) {
            throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
                backendName = backendId,
                message = "Browser PublicKeyCredential / navigator.credentials is unavailable."
            )
        }
        val reqJson = encodeCreateJson(options)
        val encoded = suspendCancellableCoroutine<String> { cont ->
            WebWebAuthnInterop.create(
                requestJson = reqJson,
                onResult = { if (cont.isActive) cont.resume(it) },
                onError = { errName, msg ->
                    if (cont.isActive) {
                        cont.resumeWithException(WebAuthnUnsupportedException(errName, backendId, msg))
                    }
                }
            )
        }
        return decodeAttestationCredential(encoded)
    }

    override suspend fun get(options: WebAuthnGetOptions): WebAuthnCredential {
        if (!isSupported) {
            throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
                backendName = backendId,
                message = "Browser PublicKeyCredential / navigator.credentials is unavailable."
            )
        }
        val reqJson = encodeGetJson(options)
        val encoded = suspendCancellableCoroutine<String> { cont ->
            WebWebAuthnInterop.get(
                requestJson = reqJson,
                onResult = { if (cont.isActive) cont.resume(it) },
                onError = { errName, msg ->
                    if (cont.isActive) {
                        cont.resumeWithException(WebAuthnUnsupportedException(errName, backendId, msg))
                    }
                }
            )
        }
        return decodeAssertionCredential(encoded)
    }

    private fun encodeCreateJson(options: WebAuthnCreateOptions): String = buildString {
        append('{')
        append("\"rp\":{\"name\":\"").append(escapeJson(options.rp.name)).append('"')
        options.rp.id?.let { append(",\"id\":\"").append(escapeJson(it)).append('"') }
        append("},")
        append("\"user\":{")
        append("\"id\":\"").append(WebAuthnBase64Url.encode(options.user.id)).append("\",")
        append("\"name\":\"").append(escapeJson(options.user.name)).append("\",")
        append("\"displayName\":\"").append(escapeJson(options.user.displayName)).append("\"")
        append("},")
        append("\"challenge\":\"").append(WebAuthnBase64Url.encode(options.challenge)).append("\",")
        append("\"pubKeyCredParams\":[")
        options.pubKeyCredParams.forEachIndexed { idx, p ->
            if (idx > 0) append(',')
            append("{\"type\":\"").append(escapeJson(p.type)).append("\",\"alg\":").append(p.alg).append('}')
        }
        append("],")
        options.timeoutMs?.let { append("\"timeout\":").append(it).append(',') }
        append("\"excludeCredentials\":[")
        options.excludeCredentials.forEachIndexed { idx, d ->
            if (idx > 0) append(',')
            append("{\"type\":\"").append(escapeJson(d.type)).append("\",\"id\":\"")
                .append(WebAuthnBase64Url.encode(d.id)).append('"')
            if (d.transports.isNotEmpty()) {
                append(",\"transports\":[")
                d.transports.forEachIndexed { ti, tr ->
                    if (ti > 0) append(',')
                    append('"').append(escapeJson(tr)).append('"')
                }
                append(']')
            }
            append('}')
        }
        append("],")
        options.authenticatorSelection?.let { sel ->
            append("\"authenticatorSelection\":{")
            var first = true
            sel.authenticatorAttachment?.let {
                append("\"authenticatorAttachment\":\"").append(escapeJson(it)).append('"')
                first = false
            }
            sel.residentKey?.let {
                if (!first) append(',')
                append("\"residentKey\":\"").append(escapeJson(it)).append('"')
                first = false
            }
            if (!first) append(',')
            append("\"requireResidentKey\":").append(sel.requireResidentKey)
            sel.userVerification?.let {
                append(",\"userVerification\":\"").append(escapeJson(it)).append('"')
            }
            append("},")
        }
        append("\"attestation\":\"").append(escapeJson(options.attestation)).append('"')
        append('}')
    }

    private fun encodeGetJson(options: WebAuthnGetOptions): String = buildString {
        append('{')
        append("\"challenge\":\"").append(WebAuthnBase64Url.encode(options.challenge)).append("\",")
        options.timeoutMs?.let { append("\"timeout\":").append(it).append(',') }
        options.rpId?.let { append("\"rpId\":\"").append(escapeJson(it)).append("\",") }
        append("\"allowCredentials\":[")
        options.allowCredentials.forEachIndexed { idx, d ->
            if (idx > 0) append(',')
            append("{\"type\":\"").append(escapeJson(d.type)).append("\",\"id\":\"")
                .append(WebAuthnBase64Url.encode(d.id)).append('"')
            if (d.transports.isNotEmpty()) {
                append(",\"transports\":[")
                d.transports.forEachIndexed { ti, tr ->
                    if (ti > 0) append(',')
                    append('"').append(escapeJson(tr)).append('"')
                }
                append(']')
            }
            append('}')
        }
        append("]")
        options.userVerification?.let {
            append(",\"userVerification\":\"").append(escapeJson(it)).append('"')
        }
        options.mediation?.let {
            append(",\"mediation\":\"").append(escapeJson(it)).append('"')
        }
        append('}')
    }

    private fun decodeAttestationCredential(encoded: String): WebAuthnCredential {
        val parts = encoded.split('\u001F')
        val id = parts.getOrElse(0) { "" }
        val rawId = WebAuthnBase64Url.decodeOrNull(parts.getOrElse(1) { "" }) ?: ByteArray(0)
        val attachment = parts.getOrNull(2)?.takeIf { it.isNotEmpty() }
        val clientData = WebAuthnBase64Url.decodeOrNull(parts.getOrElse(3) { "" }) ?: ByteArray(0)
        val attestationObj = WebAuthnBase64Url.decodeOrNull(parts.getOrElse(4) { "" }) ?: ByteArray(0)
        val transports = parts.getOrNull(5)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
        val authData = parts.getOrNull(6)?.takeIf { it.isNotEmpty() }?.let { WebAuthnBase64Url.decodeOrNull(it) }
        val pubKey = parts.getOrNull(7)?.takeIf { it.isNotEmpty() }?.let { WebAuthnBase64Url.decodeOrNull(it) }
        val alg = parts.getOrNull(8)?.takeIf { it.isNotEmpty() }?.toIntOrNull()
        return WebAuthnCredential(
            id = id,
            rawId = rawId,
            type = "public-key",
            authenticatorAttachment = attachment,
            response = WebAuthnAttestationResponse(
                clientDataJSON = clientData,
                attestationObject = attestationObj,
                transports = transports,
                authenticatorData = authData,
                publicKey = pubKey,
                publicKeyAlgorithm = alg
            )
        )
    }

    private fun decodeAssertionCredential(encoded: String): WebAuthnCredential {
        val parts = encoded.split('\u001F')
        val id = parts.getOrElse(0) { "" }
        val rawId = WebAuthnBase64Url.decodeOrNull(parts.getOrElse(1) { "" }) ?: ByteArray(0)
        val attachment = parts.getOrNull(2)?.takeIf { it.isNotEmpty() }
        val clientData = WebAuthnBase64Url.decodeOrNull(parts.getOrElse(3) { "" }) ?: ByteArray(0)
        val authData = WebAuthnBase64Url.decodeOrNull(parts.getOrElse(4) { "" }) ?: ByteArray(0)
        val sig = WebAuthnBase64Url.decodeOrNull(parts.getOrElse(5) { "" }) ?: ByteArray(0)
        val userHandle = parts.getOrNull(6)?.takeIf { it.isNotEmpty() }?.let { WebAuthnBase64Url.decodeOrNull(it) }
        return WebAuthnCredential(
            id = id,
            rawId = rawId,
            type = "public-key",
            authenticatorAttachment = attachment,
            response = WebAuthnAssertionResponse(
                clientDataJSON = clientData,
                authenticatorData = authData,
                signature = sig,
                userHandle = userHandle
            )
        )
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

internal actual fun createPlatformWebAuthnProvider(): WebAuthnProvider = WebWebAuthnProvider()
