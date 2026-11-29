package com.nexustools.knode.websockets.common

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding

/**
 * RFC 6455 opening handshake key computation, HTTP header validation, subprotocol negotiation,
 * and RFC 7692 `permessage-deflate` extension negotiation.
 */
object WsHandshakeValidator {
    const val WEBSOCKET_GUID: String = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    const val WEBSOCKET_VERSION: String = "13"

    fun computeAcceptKey(clientKey: String): String {
        val trimmed = clientKey.trim()
        val combined = (trimmed + WEBSOCKET_GUID).encodeToByteArray()
        return WsCryptoHelper.sha1(combined).toString(KNodeBufferEncoding.BASE64)
    }

    fun generateClientKey(): String =
        WsCryptoHelper.randomBytes(16).toString(KNodeBufferEncoding.BASE64)

    fun isValidClientKey(key: String): Boolean {
        val trimmed = key.trim()
        if (trimmed.length != 24 || !trimmed.endsWith("==")) return false
        for (i in 0 until 22) {
            val ch = trimmed[i]
            val valid = (ch in 'A'..'Z') || (ch in 'a'..'z') || (ch in '0'..'9') || ch == '+' || ch == '/'
            if (!valid) return false
        }
        return KNodeBuffer.from(trimmed, KNodeBufferEncoding.BASE64).length == 16
    }

    fun createClientHandshake(
        protocols: List<String> = emptyList(),
        deflate: WsDeflateConfig? = null
    ): WsClientHandshakeInfo {
        val key = generateClientKey()
        val expectedAccept = computeAcceptKey(key)
        return WsClientHandshakeInfo(
            key = key,
            expectedAccept = expectedAccept,
            requestedProtocols = protocols.map { it.trim() }.filter { it.isNotEmpty() },
            requestedDeflate = deflate?.takeIf { it.enabled }
        )
    }

    fun buildClientRequestHeaders(
        hostHeader: String,
        clientInfo: WsClientHandshakeInfo,
        extraHeaders: Map<String, String> = emptyMap(),
        origin: String? = null
    ): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((k, v) in extraHeaders) {
            out[k] = v
        }
        out["Host"] = hostHeader
        out["Upgrade"] = "websocket"
        out["Connection"] = "Upgrade"
        out["Sec-WebSocket-Key"] = clientInfo.key
        out["Sec-WebSocket-Version"] = WEBSOCKET_VERSION
        if (origin != null) {
            out["Origin"] = origin
        }
        if (clientInfo.requestedProtocols.isNotEmpty()) {
            out["Sec-WebSocket-Protocol"] = clientInfo.requestedProtocols.joinToString(", ")
        }
        val deflate = clientInfo.requestedDeflate
        if (deflate != null && deflate.enabled) {
            out["Sec-WebSocket-Extensions"] = buildClientDeflateOffer(deflate).format()
        }
        return out
    }

    fun validateServerResponse(
        statusCode: Int,
        headers: Map<String, String>,
        clientInfo: WsClientHandshakeInfo
    ): WsHandshakeResult {
        if (statusCode != 101) {
            throw WsException(
                message = "Unexpected server WebSocket handshake status: $statusCode (expected 101 Switching Protocols)",
                httpStatusCode = statusCode,
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_HANDSHAKE_STATUS"
            )
        }
        val normalized = normalizeHeaders(headers)
        val upgrade = normalized["upgrade"]?.trim()?.lowercase()
        if (upgrade != "websocket") {
            throw WsException(
                message = "Invalid Upgrade header in WebSocket handshake response: '${normalized["upgrade"]}'",
                httpStatusCode = 400,
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_INVALID_UPGRADE_HEADER"
            )
        }
        if (!hasHeaderToken(normalized["connection"], "upgrade")) {
            throw WsException(
                message = "Missing 'Upgrade' token in Connection header: '${normalized["connection"]}'",
                httpStatusCode = 400,
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_INVALID_CONNECTION_HEADER"
            )
        }

        val accept = normalized["sec-websocket-accept"]?.trim()
        if (accept != clientInfo.expectedAccept) {
            throw WsException(
                message = "Invalid Sec-WebSocket-Accept header: expected '${clientInfo.expectedAccept}', got '$accept'",
                httpStatusCode = 400,
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_INVALID_ACCEPT"
            )
        }

        val negotiatedProtocol = normalized["sec-websocket-protocol"]?.trim()?.ifEmpty { null }
        if (normalized.containsKey("sec-websocket-protocol")) {
            if (negotiatedProtocol == null) {
                throw WsException(
                    message = "Empty Sec-WebSocket-Protocol header in handshake response",
                    httpStatusCode = 400,
                    closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                    code = "ERR_WS_INVALID_SUBPROTOCOL"
                )
            }
            if (clientInfo.requestedProtocols.isEmpty() || !clientInfo.requestedProtocols.contains(negotiatedProtocol)) {
                throw WsException(
                    message = "Server selected unrequested WebSocket subprotocol '$negotiatedProtocol'",
                    httpStatusCode = 400,
                    closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                    code = "ERR_WS_INVALID_SUBPROTOCOL"
                )
            }
        }

        val extHeaders = WsExtensionHeader.parseAll(normalized["sec-websocket-extensions"])
        val negotiatedDeflate = negotiateClientDeflate(extHeaders, clientInfo.requestedDeflate)

        return WsHandshakeResult(
            acceptKey = accept,
            protocol = negotiatedProtocol,
            deflateConfig = negotiatedDeflate,
            responseHeaders = normalized
        )
    }

    fun validateClientRequest(
        method: String?,
        headers: Map<String, String>,
        supportedProtocols: List<String> = emptyList(),
        deflateConfig: WsDeflateConfig? = null,
        selectProtocol: ((List<String>) -> String?)? = null
    ): WsHandshakeResult {
        if (!method.equals("GET", ignoreCase = true)) {
            throw WsException(
                message = "WebSocket upgrade request must use GET method, got '$method'",
                httpStatusCode = 405,
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_METHOD_NOT_ALLOWED"
            )
        }
        val normalized = normalizeHeaders(headers)
        val upgrade = normalized["upgrade"]?.trim()?.lowercase()
        if (upgrade != "websocket") {
            throw WsException(
                message = "Missing or invalid Upgrade header: '${normalized["upgrade"]}'",
                httpStatusCode = 400,
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_INVALID_UPGRADE_HEADER"
            )
        }
        if (!hasHeaderToken(normalized["connection"], "upgrade")) {
            throw WsException(
                message = "Missing 'Upgrade' token in Connection header",
                httpStatusCode = 400,
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_INVALID_CONNECTION_HEADER"
            )
        }

        val version = normalized["sec-websocket-version"]?.trim()
        if (version != WEBSOCKET_VERSION) {
            throw WsException(
                message = "Unsupported Sec-WebSocket-Version '$version' (only version 13 supported)",
                httpStatusCode = 426,
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_UNSUPPORTED_VERSION"
            )
        }

        val clientKey = normalized["sec-websocket-key"]?.trim().orEmpty()
        if (!isValidClientKey(clientKey)) {
            throw WsException(
                message = "Invalid Sec-WebSocket-Key header",
                httpStatusCode = 400,
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_INVALID_KEY"
            )
        }

        val acceptKey = computeAcceptKey(clientKey)
        val offeredProtocols = parseProtocolHeader(normalized["sec-websocket-protocol"])
        val selectedProtocol = resolveServerProtocol(offeredProtocols, supportedProtocols, selectProtocol)

        val offers = WsExtensionHeader.parseAll(normalized["sec-websocket-extensions"])
        val negotiatedDeflate = if (deflateConfig != null && deflateConfig.enabled) {
            negotiateServerDeflate(offers, deflateConfig)
        } else {
            null
        }

        val responseHeaders = LinkedHashMap<String, String>()
        responseHeaders["Upgrade"] = "websocket"
        responseHeaders["Connection"] = "Upgrade"
        responseHeaders["Sec-WebSocket-Accept"] = acceptKey
        if (selectedProtocol != null) {
            responseHeaders["Sec-WebSocket-Protocol"] = selectedProtocol
        }
        if (negotiatedDeflate != null) {
            responseHeaders["Sec-WebSocket-Extensions"] = buildServerDeflateResponse(negotiatedDeflate).format()
        }

        return WsHandshakeResult(
            acceptKey = acceptKey,
            protocol = selectedProtocol,
            deflateConfig = negotiatedDeflate,
            responseHeaders = responseHeaders
        )
    }

    fun parseProtocolHeader(headerValue: String?): List<String> {
        if (headerValue.isNullOrBlank()) return emptyList()
        return headerValue.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun resolveServerProtocol(
        offered: List<String>,
        supported: List<String>,
        selector: ((List<String>) -> String?)?
    ): String? {
        if (offered.isEmpty()) return null
        if (selector != null) {
            val picked = selector(offered)?.trim()?.ifEmpty { null }
            if (picked != null && !offered.contains(picked)) {
                throw WsException(
                    message = "Protocol selector returned '$picked' which was not offered by client ($offered)",
                    httpStatusCode = 400,
                    closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                    code = "ERR_WS_INVALID_SUBPROTOCOL"
                )
            }
            return picked
        }
        if (supported.isEmpty()) return null
        return offered.firstOrNull { supported.contains(it) }
    }

    private fun buildClientDeflateOffer(config: WsDeflateConfig): WsExtensionHeader {
        val params = LinkedHashMap<String, String?>()
        if (config.clientNoContextTakeover) {
            params["client_no_context_takeover"] = null
        }
        if (config.serverNoContextTakeover) {
            params["server_no_context_takeover"] = null
        }
        params["client_max_window_bits"] = if (config.clientMaxWindowBits < 15) {
            config.clientMaxWindowBits.toString()
        } else {
            null
        }
        if (config.serverMaxWindowBits < 15) {
            params["server_max_window_bits"] = config.serverMaxWindowBits.toString()
        }
        return WsExtensionHeader(WsPerMessageDeflate.EXTENSION_NAME, params)
    }

    private fun buildServerDeflateResponse(config: WsDeflateConfig): WsExtensionHeader {
        val params = LinkedHashMap<String, String?>()
        if (config.serverNoContextTakeover) {
            params["server_no_context_takeover"] = null
        }
        if (config.clientNoContextTakeover) {
            params["client_no_context_takeover"] = null
        }
        if (config.serverMaxWindowBits < 15) {
            params["server_max_window_bits"] = config.serverMaxWindowBits.toString()
        }
        if (config.clientMaxWindowBits < 15) {
            params["client_max_window_bits"] = config.clientMaxWindowBits.toString()
        }
        return WsExtensionHeader(WsPerMessageDeflate.EXTENSION_NAME, params)
    }

    private fun negotiateClientDeflate(
        responseExtensions: List<WsExtensionHeader>,
        requested: WsDeflateConfig?
    ): WsDeflateConfig? {
        if (responseExtensions.isEmpty()) return null
        if (requested == null || !requested.enabled) {
            throw WsException(
                message = "Server returned WebSocket extensions ($responseExtensions) when none were requested",
                httpStatusCode = 400,
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_UNEXPECTED_EXTENSION"
            )
        }
        if (responseExtensions.size > 1 || responseExtensions[0].name != WsPerMessageDeflate.EXTENSION_NAME) {
            throw WsException(
                message = "Server returned unsupported WebSocket extensions: $responseExtensions",
                httpStatusCode = 400,
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_UNSUPPORTED_EXTENSION"
            )
        }
        val params = responseExtensions[0].params
        var serverNoCtx = requested.serverNoContextTakeover
        var clientNoCtx = requested.clientNoContextTakeover
        var serverMaxBits = requested.serverMaxWindowBits
        var clientMaxBits = requested.clientMaxWindowBits

        for ((key, value) in params) {
            when (key) {
                "server_no_context_takeover" -> {
                    requireNullParam(key, value)
                    serverNoCtx = true
                }
                "client_no_context_takeover" -> {
                    requireNullParam(key, value)
                    clientNoCtx = true
                }
                "server_max_window_bits" -> {
                    val bits = parseWindowBits(key, value)
                    if (bits > requested.serverMaxWindowBits) {
                        throw WsException(
                            message = "Server negotiated server_max_window_bits=$bits > requested ${requested.serverMaxWindowBits}",
                            httpStatusCode = 400,
                            closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                            code = "ERR_WS_INVALID_EXTENSION_PARAM"
                        )
                    }
                    serverMaxBits = bits
                }
                "client_max_window_bits" -> {
                    val bits = parseWindowBits(key, value)
                    if (bits > requested.clientMaxWindowBits) {
                        throw WsException(
                            message = "Server negotiated client_max_window_bits=$bits > requested ${requested.clientMaxWindowBits}",
                            httpStatusCode = 400,
                            closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                            code = "ERR_WS_INVALID_EXTENSION_PARAM"
                        )
                    }
                    clientMaxBits = bits
                }
                else -> {
                    throw WsException(
                        message = "Unknown permessage-deflate parameter '$key' in server response",
                        httpStatusCode = 400,
                        closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                        code = "ERR_WS_INVALID_EXTENSION_PARAM"
                    )
                }
            }
        }
        return requested.copy(
            enabled = true,
            serverNoContextTakeover = serverNoCtx,
            clientNoContextTakeover = clientNoCtx,
            serverMaxWindowBits = serverMaxBits,
            clientMaxWindowBits = clientMaxBits
        )
    }

    private fun negotiateServerDeflate(
        offers: List<WsExtensionHeader>,
        serverDefaults: WsDeflateConfig
    ): WsDeflateConfig? {
        for (offer in offers) {
            if (offer.name != WsPerMessageDeflate.EXTENSION_NAME) continue
            var valid = true
            var serverNoCtx = serverDefaults.serverNoContextTakeover
            var clientNoCtx = serverDefaults.clientNoContextTakeover
            var serverMaxBits = serverDefaults.serverMaxWindowBits
            var clientMaxBits = serverDefaults.clientMaxWindowBits
            var hasClientMaxBits = false

            for ((key, value) in offer.params) {
                when (key) {
                    "server_no_context_takeover" -> {
                        if (value != null) {
                            valid = false
                            break
                        }
                        serverNoCtx = true
                    }
                    "client_no_context_takeover" -> {
                        if (value != null) {
                            valid = false
                            break
                        }
                        clientNoCtx = true
                    }
                    "server_max_window_bits" -> {
                        val bits = value?.toIntOrNull()
                        if (bits == null || bits !in 8..15) {
                            valid = false
                            break
                        }
                        serverMaxBits = minOf(serverMaxBits, bits)
                    }
                    "client_max_window_bits" -> {
                        hasClientMaxBits = true
                        if (value != null) {
                            val bits = value.toIntOrNull()
                            if (bits == null || bits !in 8..15) {
                                valid = false
                                break
                            }
                            clientMaxBits = minOf(clientMaxBits, bits)
                        }
                    }
                    else -> {
                        valid = false
                        break
                    }
                }
            }
            if (!valid) continue
            if (!hasClientMaxBits && serverDefaults.clientMaxWindowBits < 15) {
                // Client did not indicate support for custom client_max_window_bits; keep 15 or skip if required
                clientMaxBits = 15
            }
            return serverDefaults.copy(
                enabled = true,
                serverNoContextTakeover = serverNoCtx,
                clientNoContextTakeover = clientNoCtx,
                serverMaxWindowBits = serverMaxBits,
                clientMaxWindowBits = clientMaxBits
            )
        }
        return null
    }

    private fun requireNullParam(key: String, value: String?) {
        if (value != null) {
            throw WsException(
                message = "Parameter '$key' must not carry a value (got '$value')",
                httpStatusCode = 400,
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_INVALID_EXTENSION_PARAM"
            )
        }
    }

    private fun parseWindowBits(key: String, value: String?): Int {
        val bits = value?.toIntOrNull()
        if (bits == null || bits !in 8..15) {
            throw WsException(
                message = "Invalid value '$value' for $key (expected integer 8..15)",
                httpStatusCode = 400,
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_INVALID_EXTENSION_PARAM"
            )
        }
        return bits
    }

    private fun normalizeHeaders(headers: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>(headers.size)
        for ((k, v) in headers) {
            val lower = k.lowercase()
            val existing = out[lower]
            out[lower] = if (existing == null) v else "$existing, $v"
        }
        return out
    }

    private fun hasHeaderToken(headerValue: String?, expectedLower: String): Boolean {
        if (headerValue.isNullOrBlank()) return false
        return headerValue.split(',').any { it.trim().lowercase() == expectedLower }
    }
}
