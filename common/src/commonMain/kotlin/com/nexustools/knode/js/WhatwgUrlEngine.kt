package com.nexustools.knode.js

internal class WhatwgUrlState(
    var protocol: String,
    var username: String,
    var password: String,
    var hostname: String,
    var port: String,
    var pathname: String,
    var search: String,
    var hash: String,
    val isSpecial: Boolean,
    val hasAuthority: Boolean
) {
    val host: String
        get() = if (port.isEmpty()) hostname else "$hostname:$port"

    val origin: String
        get() = if (isSpecial && protocol != "file:" && hostname.isNotEmpty()) {
            "$protocol//$host"
        } else {
            "null"
        }

    val href: String
        get() = buildString {
            append(protocol)
            if (hasAuthority) {
                append("//")
                if (username.isNotEmpty() || password.isNotEmpty()) {
                    append(username)
                    if (password.isNotEmpty()) {
                        append(':')
                        append(password)
                    }
                    append('@')
                }
                append(host)
            }
            append(pathname)
            append(search)
            append(hash)
        }

    companion object {
        private val SPECIAL_PORTS = mapOf(
            "http" to "80",
            "https" to "443",
            "ws" to "80",
            "wss" to "443",
            "ftp" to "21",
            "file" to ""
        )

        fun defaultPortFor(scheme: String): String? = SPECIAL_PORTS[scheme]

        fun canParse(rawInput: String, rawBase: String? = null): Boolean =
            parseOrNull(rawInput, rawBase) != null

        fun parse(rawInput: String, rawBase: String? = null): WhatwgUrlState =
            parseOrNull(rawInput, rawBase) ?: throw TypeError("Invalid URL: $rawInput")

        private fun parseOrNull(rawInput: String, rawBase: String?): WhatwgUrlState? {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty() && rawBase == null) return null
            val baseState = if (rawBase != null) parseAbsoluteOrNull(rawBase.trim()) ?: return null else null
            val schemeEnd = findSchemeEnd(trimmed)
            if (schemeEnd > 0) {
                val scheme = trimmed.substring(0, schemeEnd).lowercase()
                if (baseState != null && scheme == baseState.protocol.removeSuffix(":") && !trimmed.startsWith("//", startIndex = schemeEnd + 1) && isSpecialScheme(scheme)) {
                    return resolveRelativeOrNull(trimmed.substring(schemeEnd + 1), baseState)
                }
                return parseAbsoluteOrNull(trimmed)
            }
            if (baseState == null) return null
            return resolveRelativeOrNull(trimmed, baseState)
        }

        private fun parseAbsoluteOrNull(input: String): WhatwgUrlState? {
            val schemeEnd = findSchemeEnd(input)
            if (schemeEnd <= 0) return null
            val scheme = input.substring(0, schemeEnd).lowercase()
            val protocol = "$scheme:"
            val isSpecial = isSpecialScheme(scheme)
            var rest = input.substring(schemeEnd + 1)
            if (isSpecial && scheme != "file" && !rest.startsWith("//")) {
                val trimmedSlashes = rest.trimStart('/')
                rest = "//$trimmedSlashes"
            }

            var hash = ""
            val hashIdx = rest.indexOf('#')
            if (hashIdx >= 0) {
                hash = encodeFragment(rest.substring(hashIdx))
                rest = rest.substring(0, hashIdx)
            }

            var search = ""
            val queryIdx = rest.indexOf('?')
            if (queryIdx >= 0) {
                search = encodeQuery(rest.substring(queryIdx))
                rest = rest.substring(0, queryIdx)
            }

            if (rest.startsWith("//")) {
                val afterSlashes = rest.substring(2)
                val slashIdx = afterSlashes.indexOf('/')
                val authority = if (slashIdx >= 0) afterSlashes.substring(0, slashIdx) else afterSlashes
                val rawPath = if (slashIdx >= 0) afterSlashes.substring(slashIdx) else if (isSpecial) "/" else ""
                val parts = parseAuthorityOrNull(authority, scheme, isSpecial) ?: return null
                val normalizedPath = normalizePath(rawPath)
                return WhatwgUrlState(
                    protocol = protocol,
                    username = parts.username,
                    password = parts.password,
                    hostname = parts.hostname,
                    port = parts.port,
                    pathname = normalizedPath,
                    search = search,
                    hash = hash,
                    isSpecial = isSpecial,
                    hasAuthority = true
                )
            }

            return WhatwgUrlState(
                protocol = protocol,
                username = "",
                password = "",
                hostname = "",
                port = "",
                pathname = rest,
                search = search,
                hash = hash,
                isSpecial = isSpecial,
                hasAuthority = false
            )
        }

        private fun resolveRelativeOrNull(rel: String, base: WhatwgUrlState): WhatwgUrlState? {
            if (rel.isEmpty()) {
                return WhatwgUrlState(
                    protocol = base.protocol,
                    username = base.username,
                    password = base.password,
                    hostname = base.hostname,
                    port = base.port,
                    pathname = base.pathname,
                    search = base.search,
                    hash = "",
                    isSpecial = base.isSpecial,
                    hasAuthority = base.hasAuthority
                )
            }
            if (rel.startsWith("//")) {
                return parseAbsoluteOrNull("${base.protocol}$rel")
            }
            var rest = rel
            var hash = ""
            val hashIdx = rest.indexOf('#')
            if (hashIdx >= 0) {
                hash = encodeFragment(rest.substring(hashIdx))
                rest = rest.substring(0, hashIdx)
            }
            if (rest.isEmpty()) {
                return WhatwgUrlState(
                    protocol = base.protocol,
                    username = base.username,
                    password = base.password,
                    hostname = base.hostname,
                    port = base.port,
                    pathname = base.pathname,
                    search = base.search,
                    hash = hash,
                    isSpecial = base.isSpecial,
                    hasAuthority = base.hasAuthority
                )
            }
            if (rest.startsWith("?")) {
                return WhatwgUrlState(
                    protocol = base.protocol,
                    username = base.username,
                    password = base.password,
                    hostname = base.hostname,
                    port = base.port,
                    pathname = base.pathname,
                    search = encodeQuery(rest),
                    hash = hash,
                    isSpecial = base.isSpecial,
                    hasAuthority = base.hasAuthority
                )
            }
            var search = ""
            val queryIdx = rest.indexOf('?')
            if (queryIdx >= 0) {
                search = encodeQuery(rest.substring(queryIdx))
                rest = rest.substring(0, queryIdx)
            }
            val resolvedPath = if (rest.startsWith("/")) {
                normalizePath(rest)
            } else if (rest.isEmpty()) {
                base.pathname
            } else {
                val baseDir = base.pathname.substringBeforeLast('/', "")
                val combined = if (baseDir.isEmpty()) "/$rest" else "$baseDir/$rest"
                normalizePath(combined)
            }
            return WhatwgUrlState(
                protocol = base.protocol,
                username = base.username,
                password = base.password,
                hostname = base.hostname,
                port = base.port,
                pathname = resolvedPath,
                search = search,
                hash = hash,
                isSpecial = base.isSpecial,
                hasAuthority = base.hasAuthority
            )
        }

        private data class AuthorityParts(
            val username: String,
            val password: String,
            val hostname: String,
            val port: String
        )

        private fun parseAuthorityOrNull(authority: String, scheme: String, isSpecial: Boolean): AuthorityParts? {
            if (isSpecial && scheme != "file" && authority.isEmpty()) return null
            val atIdx = authority.lastIndexOf('@')
            val userInfo = if (atIdx >= 0) authority.substring(0, atIdx) else ""
            val hostPort = if (atIdx >= 0) authority.substring(atIdx + 1) else authority

            val colonUser = userInfo.indexOf(':')
            val username = if (userInfo.isEmpty()) "" else if (colonUser >= 0) userInfo.substring(0, colonUser) else userInfo
            val password = if (colonUser >= 0) userInfo.substring(colonUser + 1) else ""

            if (isSpecial && scheme != "file" && hostPort.isEmpty()) return null

            val hostName: String
            var port = ""
            if (hostPort.startsWith("[")) {
                val closeBracket = hostPort.indexOf(']')
                if (closeBracket < 0) return null
                hostName = hostPort.substring(0, closeBracket + 1).lowercase()
                val tail = hostPort.substring(closeBracket + 1)
                if (tail.isNotEmpty()) {
                    if (!tail.startsWith(":")) return null
                    port = validatePortOrNull(tail.substring(1), scheme) ?: return null
                }
            } else {
                val colonIdx = hostPort.lastIndexOf(':')
                if (colonIdx >= 0) {
                    hostName = validateHostOrNull(hostPort.substring(0, colonIdx), scheme, isSpecial) ?: return null
                    port = validatePortOrNull(hostPort.substring(colonIdx + 1), scheme) ?: return null
                } else {
                    hostName = validateHostOrNull(hostPort, scheme, isSpecial) ?: return null
                }
            }
            return AuthorityParts(username, password, hostName, port)
        }

        private fun validateHostOrNull(host: String, scheme: String, isSpecial: Boolean): String? {
            if (isSpecial && scheme != "file" && host.isEmpty()) return null
            for (ch in host) {
                if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' || ch == '/' || ch == '?' || ch == '#') {
                    return null
                }
            }
            return if (isSpecial) host.lowercase() else host
        }

        private fun validatePortOrNull(rawPort: String, scheme: String): String? {
            if (rawPort.isEmpty()) return ""
            val num = rawPort.toIntOrNull() ?: return null
            if (num !in 0..65535) return null
            val clean = num.toString()
            return if (SPECIAL_PORTS[scheme] == clean) "" else clean
        }

        fun normalizePath(rawPath: String): String {
            if (rawPath.isEmpty()) return "/"
            val trailingSlash = rawPath.endsWith("/")
            val segments = rawPath.split('/')
            val out = ArrayList<String>(segments.size)
            for (seg in segments) {
                when (seg) {
                    "", "." -> Unit
                    ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1)
                    else -> out.add(encodePathSegment(seg))
                }
            }
            if (out.isEmpty()) return "/"
            val joined = "/" + out.joinToString("/")
            return if (trailingSlash && !joined.endsWith("/")) "$joined/" else joined
        }

        private fun encodePathSegment(seg: String): String {
            val sb = StringBuilder(seg.length)
            for (ch in seg) {
                when {
                    ch.code <= 0x20 || ch == '"' || ch == '<' || ch == '>' || ch == '`' || ch == '?' || ch == '#' || ch.code > 0x7E ->
                        sb.append(DefaultSystemJsRuntime.encodeURIComponent(ch.toString()))
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        fun encodeQuery(raw: String): String {
            if (raw.isEmpty() || raw == "?") return ""
            val body = if (raw.startsWith("?")) raw.substring(1) else raw
            val sb = StringBuilder(body.length + 1)
            sb.append('?')
            for (ch in body) {
                when {
                    ch == ' ' || ch == '"' || ch == '<' || ch == '>' || ch == '\'' || ch.code < 0x20 || ch.code > 0x7E ->
                        sb.append(DefaultSystemJsRuntime.encodeURIComponent(ch.toString()))
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        fun encodeFragment(raw: String): String {
            if (raw.isEmpty() || raw == "#") return ""
            val body = if (raw.startsWith("#")) raw.substring(1) else raw
            val sb = StringBuilder(body.length + 1)
            sb.append('#')
            for (ch in body) {
                when {
                    ch == ' ' || ch == '"' || ch == '<' || ch == '>' || ch == '`' || ch.code < 0x20 || ch.code > 0x7E ->
                        sb.append(DefaultSystemJsRuntime.encodeURIComponent(ch.toString()))
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        private fun findSchemeEnd(s: String): Int {
            if (s.isEmpty() || s[0] !in 'A'..'Z' && s[0] !in 'a'..'z') return -1
            for (i in 1 until s.length) {
                val c = s[i]
                if (c == ':') return i
                val valid = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '+' || c == '-' || c == '.'
                if (!valid) return -1
            }
            return -1
        }

        private fun isSpecialScheme(scheme: String): Boolean =
            SPECIAL_PORTS.containsKey(scheme)

        fun parseQueryString(raw: String): MutableList<Pair<String, String>> {
            val cleaned = if (raw.startsWith("?")) raw.substring(1) else raw
            if (cleaned.isEmpty()) return mutableListOf()
            val out = mutableListOf<Pair<String, String>>()
            for (part in cleaned.split('&')) {
                if (part.isEmpty()) continue
                val eq = part.indexOf('=')
                val k = if (eq >= 0) decodeFormComponent(part.substring(0, eq)) else decodeFormComponent(part)
                val v = if (eq >= 0) decodeFormComponent(part.substring(eq + 1)) else ""
                out.add(k to v)
            }
            return out
        }

        fun serializeQueryPairs(entries: List<Pair<String, String>>): String =
            entries.joinToString("&") { (k, v) -> "${encodeFormComponent(k)}=${encodeFormComponent(v)}" }

        private fun encodeFormComponent(value: String): String {
            val bytes = value.encodeToByteArray()
            val out = StringBuilder(bytes.size)
            for (b in bytes) {
                val c = b.toInt() and 0xFF
                when {
                    c == ' '.code -> out.append('+')
                    c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code || c in '0'.code..'9'.code ||
                        c == '*'.code || c == '-'.code || c == '.'.code || c == '_'.code -> out.append(c.toChar())
                    else -> {
                        out.append('%')
                        out.append(HEX[(c ushr 4) and 0xF])
                        out.append(HEX[c and 0xF])
                    }
                }
            }
            return out.toString()
        }

        private fun decodeFormComponent(value: String): String {
            val replaced = value.replace('+', ' ')
            val out = ArrayList<Byte>(replaced.length)
            var i = 0
            while (i < replaced.length) {
                val ch = replaced[i]
                if (ch == '%' && i + 2 < replaced.length) {
                    val hi = hexDigit(replaced[i + 1])
                    val lo = hexDigit(replaced[i + 2])
                    if (hi >= 0 && lo >= 0) {
                        out.add(((hi shl 4) or lo).toByte())
                        i += 3
                        continue
                    }
                }
                val chBytes = ch.toString().encodeToByteArray()
                for (b in chBytes) out.add(b)
                i++
            }
            return out.toByteArray().decodeToString()
        }

        private fun hexDigit(ch: Char): Int = when (ch) {
            in '0'..'9' -> ch.code - '0'.code
            in 'a'..'f' -> ch.code - 'a'.code + 10
            in 'A'..'F' -> ch.code - 'A'.code + 10
            else -> -1
        }

        private const val HEX = "0123456789ABCDEF"
    }
}
