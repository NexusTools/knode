package com.nexustools.knode.modules.fetch

import com.nexustools.knode.exception.KNodeException

internal data class FetchUrlParts(
    val scheme: String,
    val authority: String,
    val path: String
)

internal object FetchUrlResolver {
    fun parse(url: String): FetchUrlParts {
        val trimmed = url.trim()
        val sep = trimmed.indexOf("://")
        if (sep <= 0) {
            throw KNodeException("Fetch URL must include scheme (http:// or https://): '$url'", code = "ERR_INVALID_URL")
        }
        val scheme = trimmed.substring(0, sep).lowercase()
        if (scheme != "http" && scheme != "https") {
            throw KNodeException("Unsupported fetch URL scheme '$scheme': '$url'", code = "ERR_INVALID_URL")
        }
        val rest = trimmed.substring(sep + 3)
        val slashPos = rest.indexOf('/')
        val queryPos = rest.indexOf('?')
        val fragPos = rest.indexOf('#')
        val endAuth = listOf(slashPos, queryPos, fragPos).filter { it >= 0 }.minOrNull() ?: rest.length
        val authority = rest.substring(0, endAuth)
        if (authority.isEmpty()) {
            throw KNodeException("Empty authority in fetch URL: '$url'", code = "ERR_INVALID_URL")
        }
        val rawPath = if (endAuth < rest.length) rest.substring(endAuth) else "/"
        val cleanPath = rawPath.substringBefore('#')
        val normalizedPath = when {
            cleanPath.isEmpty() -> "/"
            cleanPath.startsWith("?") -> "/$cleanPath"
            else -> cleanPath
        }
        return FetchUrlParts(scheme, authority, normalizedPath)
    }

    fun resolveRedirect(baseUrl: String, location: String): String {
        val loc = location.trim()
        if (loc.startsWith("http://", ignoreCase = true) || loc.startsWith("https://", ignoreCase = true)) {
            return loc
        }
        val base = parse(baseUrl)
        if (loc.startsWith("//")) {
            return "${base.scheme}:$loc"
        }
        if (loc.startsWith("/")) {
            return "${base.scheme}://${base.authority}$loc"
        }
        if (loc.startsWith("?")) {
            val baseNoQuery = base.path.substringBefore('?')
            return "${base.scheme}://${base.authority}$baseNoQuery$loc"
        }
        val dir = base.path.substringBefore('?').substringBeforeLast('/', "")
        val prefix = if (dir.isEmpty()) "/" else "$dir/"
        return "${base.scheme}://${base.authority}$prefix$loc"
    }
}
