package com.nexustools.knode.websockets.common

/**
 * Parsed RFC 6455 / RFC 9110 `Sec-WebSocket-Extensions` header element with parameters.
 */
data class WsExtensionHeader(
    val name: String,
    val params: Map<String, String?> = emptyMap()
) {
    fun format(): String {
        if (params.isEmpty()) return name
        return buildString {
            append(name)
            for ((key, value) in params) {
                append("; ").append(key)
                if (value != null) {
                    append('=').append(value)
                }
            }
        }
    }

    companion object {
        fun parseAll(headerValue: String?): List<WsExtensionHeader> {
            if (headerValue.isNullOrBlank()) return emptyList()
            val result = ArrayList<WsExtensionHeader>()
            for (rawOffer in splitOutsideQuotes(headerValue, ',')) {
                val offer = rawOffer.trim()
                if (offer.isEmpty()) continue
                val parts = splitOutsideQuotes(offer, ';')
                val extName = parts.first().trim()
                if (extName.isEmpty()) continue
                val params = LinkedHashMap<String, String?>()
                for (i in 1 until parts.size) {
                    val param = parts[i].trim()
                    if (param.isEmpty()) continue
                    val eqIdx = param.indexOf('=')
                    if (eqIdx < 0) {
                        val key = param.lowercase()
                        if (params.containsKey(key)) {
                            throw WsException(
                                message = "Duplicate WebSocket extension parameter '$key' in '$offer'",
                                httpStatusCode = 400,
                                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                                code = "ERR_WS_DUPLICATE_EXTENSION_PARAM"
                            )
                        }
                        params[key] = null
                    } else {
                        val key = param.substring(0, eqIdx).trim().lowercase()
                        val rawVal = param.substring(eqIdx + 1).trim()
                        val unquoted = if (rawVal.length >= 2 && rawVal.startsWith('"') && rawVal.endsWith('"')) {
                            rawVal.substring(1, rawVal.length - 1)
                        } else {
                            rawVal
                        }
                        if (params.containsKey(key)) {
                            throw WsException(
                                message = "Duplicate WebSocket extension parameter '$key' in '$offer'",
                                httpStatusCode = 400,
                                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                                code = "ERR_WS_DUPLICATE_EXTENSION_PARAM"
                            )
                        }
                        params[key] = unquoted
                    }
                }
                result.add(WsExtensionHeader(extName, params))
            }
            return result
        }

        private fun splitOutsideQuotes(input: String, delimiter: Char): List<String> {
            val out = ArrayList<String>()
            val current = StringBuilder()
            var inQuotes = false
            var escaped = false
            for (ch in input) {
                if (escaped) {
                    current.append(ch)
                    escaped = false
                    continue
                }
                if (ch == '\\' && inQuotes) {
                    current.append(ch)
                    escaped = true
                    continue
                }
                if (ch == '"') {
                    inQuotes = !inQuotes
                    current.append(ch)
                    continue
                }
                if (ch == delimiter && !inQuotes) {
                    out.add(current.toString())
                    current.clear()
                } else {
                    current.append(ch)
                }
            }
            out.add(current.toString())
            return out
        }
    }
}
