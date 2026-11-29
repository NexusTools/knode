package com.nexustools.knode.modules.http

import com.nexustools.knode.exception.KNodeException

internal data class ParsedHttpUrl(
    val scheme: String,
    val host: String,
    val port: Int,
    val targetPath: String,
    val hostHeader: String
)

internal object HttpUrlParser {
    fun parse(url: String, defaultPort: Int = 80): ParsedHttpUrl {
        val trimmed = url.trim()
        val schemeSep = trimmed.indexOf("://")
        val scheme: String
        val rest: String
        if (schemeSep >= 0) {
            scheme = trimmed.substring(0, schemeSep).lowercase()
            rest = trimmed.substring(schemeSep + 3)
        } else {
            scheme = if (defaultPort == 443) "https" else "http"
            rest = trimmed
        }
        val effectiveDefaultPort = when (scheme) {
            "https" -> 443
            "http" -> 80
            else -> defaultPort
        }
        val slashPos = rest.indexOf('/')
        val queryPos = rest.indexOf('?')
        val authEnd = listOf(slashPos, queryPos).filter { it >= 0 }.minOrNull() ?: rest.length
        val rawAuthority = rest.substring(0, authEnd)
        val rawPath = if (authEnd < rest.length) rest.substring(authEnd) else "/"
        val targetPath = if (rawPath.startsWith("?")) "/$rawPath" else rawPath.ifEmpty { "/" }

        val authority = rawAuthority.substringAfter('@')
        val host: String
        val port: Int?
        if (authority.startsWith("[")) {
            val closeBracket = authority.indexOf(']')
            if (closeBracket < 0) {
                throw KNodeException("Invalid IPv6 host in URL: '$url'", code = "ERR_INVALID_URL")
            }
            host = authority.substring(1, closeBracket)
            val after = authority.substring(closeBracket + 1)
            port = if (after.startsWith(":")) {
                after.substring(1).toIntOrNull()
                    ?: throw KNodeException("Invalid port in URL: '$url'", code = "ERR_INVALID_URL")
            } else {
                null
            }
        } else {
            val colon = authority.lastIndexOf(':')
            if (colon >= 0) {
                host = authority.substring(0, colon)
                val portStr = authority.substring(colon + 1)
                port = if (portStr.isEmpty()) null else {
                    portStr.toIntOrNull()
                        ?: throw KNodeException("Invalid port in URL: '$url'", code = "ERR_INVALID_URL")
                }
            } else {
                host = authority
                port = null
            }
        }
        if (host.isEmpty()) {
            throw KNodeException("Empty host in URL: '$url'", code = "ERR_INVALID_URL")
        }
        val resolvedPort = port ?: effectiveDefaultPort
        val needsBracket = ':' in host
        val bracketHost = if (needsBracket) "[$host]" else host
        val hostHeader = if (port == null || resolvedPort == effectiveDefaultPort) bracketHost else "$bracketHost:$resolvedPort"
        return ParsedHttpUrl(
            scheme = scheme,
            host = host,
            port = resolvedPort,
            targetPath = targetPath,
            hostHeader = hostHeader
        )
    }
}
