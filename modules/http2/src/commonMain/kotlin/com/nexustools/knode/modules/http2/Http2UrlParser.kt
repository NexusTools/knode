package com.nexustools.knode.modules.http2

import com.nexustools.knode.exception.KNodeException

internal data class ParsedHttp2Authority(
    val scheme: String,
    val host: String,
    val port: Int,
    val authorityHeader: String
)

internal object Http2UrlParser {
    fun parse(authority: String): ParsedHttp2Authority {
        val trimmed = authority.trim()
        val sep = trimmed.indexOf("://")
        val scheme: String
        val hostPortRaw: String
        if (sep >= 0) {
            scheme = trimmed.substring(0, sep).lowercase()
            hostPortRaw = trimmed.substring(sep + 3).substringBefore('/')
        } else {
            scheme = "http"
            hostPortRaw = trimmed.substringBefore('/')
        }
        val defaultPort = if (scheme == "https") 443 else 80
        val auth = hostPortRaw.substringAfter('@')
        val host: String
        val explicitPort: Int?
        if (auth.startsWith("[")) {
            val end = auth.indexOf(']')
            if (end < 0) throw KNodeException("Invalid IPv6 authority: '$authority'", code = "ERR_INVALID_URL")
            host = auth.substring(1, end)
            val rest = auth.substring(end + 1)
            explicitPort = if (rest.startsWith(":")) {
                rest.substring(1).toIntOrNull()
                    ?: throw KNodeException("Invalid port in authority: '$authority'", code = "ERR_INVALID_URL")
            } else {
                null
            }
        } else {
            val colon = auth.lastIndexOf(':')
            if (colon >= 0) {
                host = auth.substring(0, colon)
                val p = auth.substring(colon + 1)
                explicitPort = if (p.isEmpty()) null else {
                    p.toIntOrNull()
                        ?: throw KNodeException("Invalid port in authority: '$authority'", code = "ERR_INVALID_URL")
                }
            } else {
                host = auth
                explicitPort = null
            }
        }
        if (host.isEmpty()) throw KNodeException("Empty host in authority: '$authority'", code = "ERR_INVALID_URL")
        val port = explicitPort ?: defaultPort
        val bracketHost = if (':' in host) "[$host]" else host
        val header = if (explicitPort == null || port == defaultPort) bracketHost else "$bracketHost:$port"
        return ParsedHttp2Authority(scheme, host, port, header)
    }
}
