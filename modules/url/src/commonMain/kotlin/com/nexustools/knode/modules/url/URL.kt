package com.nexustools.knode.modules.url

import com.nexustools.knode.api.KNodeUrlObject
import com.nexustools.knode.api.KNodeUrlSearchParams
import com.nexustools.knode.exception.KNodeException

/**
 * WHATWG-compliant `URL` class with component validation, base resolution, IDNA host conversion,
 * default port stripping, and bidirectional synchronization with [URLSearchParams].
 */
class URL(
    input: String,
    base: String? = null
) : KNodeUrlObject {
    private var protocolState: String = ""
    private var usernameState: String = ""
    private var passwordState: String = ""
    private var hostState: String? = null
    private var portState: String? = null
    private var pathSegments: MutableList<String> = mutableListOf()
    private var opaquePath: Boolean = false
    private var queryState: String? = null
    private var fragmentState: String? = null
    private var updatingParams: Boolean = false

    private val searchParamsImpl: URLSearchParams = URLSearchParams()

    init {
        parseAndApply(input, base)
        searchParamsImpl.changeListener = {
            if (!updatingParams) {
                val serialized = searchParamsImpl.toString()
                queryState = if (serialized.isEmpty()) null else serialized
            }
        }
    }

    override var href: String
        get() = serializeUrl()
        set(value) {
            parseAndApply(value, null)
            syncSearchParamsFromQuery()
        }

    override val origin: String
        get() = when (protocolState) {
            "http:", "https:", "ws:", "wss:", "ftp:" -> {
                val h = host
                if (h.isEmpty()) "null" else "$protocolState//$h"
            }
            "blob:" -> {
                val inner = parseOrNull(pathname)
                if (inner != null && inner.protocolState in setOf("http:", "https:", "ws:", "wss:", "ftp:")) {
                    inner.origin
                } else {
                    "null"
                }
            }
            else -> "null"
        }

    override var protocol: String
        get() = protocolState
        set(value) {
            val cleaned = value.trim().trimEnd(':').lowercase()
            if (cleaned.isEmpty() || !isValidScheme(cleaned)) return
            val targetProtocol = "$cleaned:"
            val oldSpecial = isSpecialScheme(protocolState)
            val newSpecial = isSpecialScheme(targetProtocol)
            if (oldSpecial != newSpecial && protocolState.isNotEmpty()) return
            if (protocolState == "file:" && hostState != null && hostState!!.isNotEmpty()) return
            protocolState = targetProtocol
            if (portState == defaultPortFor(protocolState)) {
                portState = null
            }
        }

    override var username: String
        get() = usernameState
        set(value) {
            if (cannotHaveCredentialsOrPort()) return
            usernameState = percentEncodeUserinfo(value)
        }

    override var password: String
        get() = passwordState
        set(value) {
            if (cannotHaveCredentialsOrPort()) return
            passwordState = percentEncodeUserinfo(value)
        }

    override var host: String
        get() {
            val h = hostState ?: return ""
            val p = portState
            return if (p.isNullOrEmpty()) h else "$h:$p"
        }
        set(value) {
            if (opaquePath) return
            val clean = stripTabNewline(value)
            val (parsedHost, parsedPort) = parseHostPort(clean, protocolState, allowEmpty = protocolState == "file:")
                ?: return
            hostState = parsedHost
            portState = if (parsedPort == defaultPortFor(protocolState)) null else parsedPort
        }

    override var hostname: String
        get() = hostState ?: ""
        set(value) {
            if (opaquePath) return
            val clean = stripTabNewline(value)
            val parsedHost = parseHost(clean, isSpecialScheme(protocolState), allowEmpty = protocolState == "file:")
                ?: return
            hostState = parsedHost
        }

    override var port: String
        get() = portState ?: ""
        set(value) {
            if (cannotHaveCredentialsOrPort()) return
            val clean = stripTabNewline(value).trim()
            if (clean.isEmpty()) {
                portState = null
                return
            }
            val parsed = parseValidPort(clean) ?: return
            portState = if (parsed == defaultPortFor(protocolState)) null else parsed
        }

    override var pathname: String
        get() = if (opaquePath) {
            pathSegments.firstOrNull().orEmpty()
        } else if (pathSegments.isEmpty()) {
            ""
        } else {
            "/" + pathSegments.joinToString("/")
        }
        set(value) {
            if (opaquePath) return
            val normalized = if (isSpecialScheme(protocolState)) value.replace('\\', '/') else value
            pathSegments = resolvePathSegments(normalized, isSpecial = isSpecialScheme(protocolState))
        }

    override var search: String
        get() = if (queryState.isNullOrEmpty()) "" else "?$queryState"
        set(value) {
            val clean = stripTabNewline(value)
            if (clean.isEmpty() || clean == "?") {
                queryState = null
            } else {
                val stripped = if (clean.startsWith("?")) clean.substring(1) else clean
                queryState = percentEncodeQuery(stripped, isSpecialScheme(protocolState))
            }
            syncSearchParamsFromQuery()
        }

    override val searchParams: KNodeUrlSearchParams
        get() = searchParamsImpl

    override var hash: String
        get() = if (fragmentState.isNullOrEmpty()) "" else "#$fragmentState"
        set(value) {
            val clean = stripTabNewline(value)
            if (clean.isEmpty() || clean == "#") {
                fragmentState = null
            } else {
                val stripped = if (clean.startsWith("#")) clean.substring(1) else clean
                fragmentState = percentEncodeFragment(stripped)
            }
        }

    fun toJSON(): String = href

    override fun toString(): String = href

    override fun equals(other: Any?): Boolean = other is URL && other.href == href

    override fun hashCode(): Int = href.hashCode()

    private fun syncSearchParamsFromQuery() {
        updatingParams = true
        try {
            searchParamsImpl.resetFromQuery(queryState.orEmpty())
        } finally {
            updatingParams = false
        }
    }

    private fun cannotHaveCredentialsOrPort(): Boolean =
        hostState.isNullOrEmpty() || protocolState == "file:"

    private fun serializeUrl(): String = buildString {
        append(protocolState)
        val h = hostState
        if (h != null) {
            append("//")
            if (usernameState.isNotEmpty() || passwordState.isNotEmpty()) {
                append(usernameState)
                if (passwordState.isNotEmpty()) {
                    append(':')
                    append(passwordState)
                }
                append('@')
            }
            append(h)
            val p = portState
            if (!p.isNullOrEmpty()) {
                append(':')
                append(p)
            }
        }
        append(pathname)
        val q = queryState
        if (q != null) {
            append('?')
            append(q)
        }
        val f = fragmentState
        if (f != null) {
            append('#')
            append(f)
        }
    }

    private fun parseAndApply(rawInput: String, base: String?) {
        val baseUrl = if (base != null) parseBaseOrThrow(base) else null
        val cleaned = stripTabNewline(trimControlAndSpace(rawInput))

        val schemeMatch = findScheme(cleaned)
        if (schemeMatch != null) {
            val scheme = schemeMatch.lowercase()
            val proto = "$scheme:"
            val afterScheme = cleaned.substring(scheme.length + 1)

            if (proto == "file:") {
                parseFileUrl(afterScheme, baseUrl)
                syncSearchParamsFromQuery()
                return
            }

            if (isSpecialScheme(proto)) {
                val rest = afterScheme.replace('\\', '/')
                if (baseUrl != null && baseUrl.protocolState == proto && !rest.startsWith("//")) {
                    // Relative path with matching special scheme, e.g. URL("http:foo", "http://example.com/bar")
                    copyFrom(baseUrl)
                    applySpecialRelative(rest)
                    syncSearchParamsFromQuery()
                    return
                }
                val strippedSlashes = rest.trimStart('/')
                parseAuthorityAndRemainder(proto, strippedSlashes, special = true)
                syncSearchParamsFromQuery()
                return
            }

            // Non-special scheme with explicit protocol
            protocolState = proto
            if (afterScheme.startsWith("//")) {
                parseAuthorityAndRemainder(proto, afterScheme.substring(2), special = false)
            } else {
                hostState = null
                portState = null
                usernameState = ""
                passwordState = ""
                val (pathPart, queryPart, fragPart) = splitPathQueryFragment(afterScheme)
                if (pathPart.startsWith("/")) {
                    opaquePath = false
                    pathSegments = resolvePathSegments(pathPart, isSpecial = false)
                } else {
                    opaquePath = true
                    pathSegments = mutableListOf(percentEncodeC0AndControl(pathPart))
                }
                queryState = queryPart?.let { percentEncodeQuery(it, special = false) }
                fragmentState = fragPart?.let { percentEncodeFragment(it) }
            }
            syncSearchParamsFromQuery()
            return
        }

        // Relative URL requires base
        if (baseUrl == null) {
            throw invalidUrlError(rawInput)
        }
        if (baseUrl.opaquePath && !cleaned.startsWith("#")) {
            throw invalidUrlError(rawInput)
        }

        copyFrom(baseUrl)
        if (cleaned.isEmpty()) {
            syncSearchParamsFromQuery()
            return
        }

        if (cleaned.startsWith("#")) {
            fragmentState = percentEncodeFragment(cleaned.substring(1))
            syncSearchParamsFromQuery()
            return
        }

        if (cleaned.startsWith("?")) {
            val (qPart, fPart) = splitQueryAndFragment(cleaned.substring(1))
            queryState = percentEncodeQuery(qPart, isSpecialScheme(protocolState))
            fragmentState = fPart?.let { percentEncodeFragment(it) }
            syncSearchParamsFromQuery()
            return
        }

        val normalizedInput = if (isSpecialScheme(protocolState)) cleaned.replace('\\', '/') else cleaned
        if (normalizedInput.startsWith("//")) {
            if (protocolState == "file:") {
                parseFileUrl(normalizedInput, baseUrl)
            } else {
                parseAuthorityAndRemainder(protocolState, normalizedInput.substring(2), isSpecialScheme(protocolState))
            }
            syncSearchParamsFromQuery()
            return
        }

        applySpecialRelative(normalizedInput)
        syncSearchParamsFromQuery()
    }

    private fun parseFileUrl(afterSchemeRaw: String, baseUrl: URL?) {
        val afterScheme = afterSchemeRaw.replace('\\', '/')
        protocolState = "file:"
        usernameState = ""
        passwordState = ""
        portState = null
        opaquePath = false

        val (body, queryPart, fragPart) = splitPathQueryFragment(afterScheme)
        queryState = queryPart?.let { percentEncodeQuery(it, special = true) }
        fragmentState = fragPart?.let { percentEncodeFragment(it) }

        if (body.startsWith("//")) {
            val withoutDouble = body.substring(2)
            val slashIdx = withoutDouble.indexOf('/')
            val rawHost = if (slashIdx < 0) withoutDouble else withoutDouble.substring(0, slashIdx)
            val rawPath = if (slashIdx < 0) "/" else withoutDouble.substring(slashIdx)
            if (isWindowsDriveLetter(rawHost) && !withoutDouble.startsWith("/")) {
                hostState = ""
                pathSegments = resolvePathSegments("/${normalizeWindowsDrivePipe(withoutDouble)}", isSpecial = true)
            } else {
                val parsedHost = if (rawHost.equals("localhost", ignoreCase = true) || rawHost.isEmpty()) {
                    ""
                } else {
                    parseHost(rawHost, special = true, allowEmpty = true) ?: throw invalidUrlError("file:$afterScheme")
                }
                hostState = parsedHost
                val normalizedPath = if (parsedHost.isEmpty()) {
                    val trimmedRaw = rawPath.trimStart('/')
                    if (isWindowsDriveLetterPrefix(trimmedRaw)) "/${normalizeWindowsDrivePipe(trimmedRaw)}" else rawPath
                } else {
                    rawPath
                }
                pathSegments = resolvePathSegments(normalizedPath, isSpecial = true)
            }
        } else {
            val slashPath = body.trimStart('/')
            if (isWindowsDriveLetterPrefix(slashPath)) {
                hostState = ""
                pathSegments = resolvePathSegments("/${normalizeWindowsDrivePipe(slashPath)}", isSpecial = true)
            } else if (body.startsWith("/")) {
                hostState = baseUrl?.takeIf { it.protocolState == "file:" }?.hostState ?: ""
                pathSegments = resolvePathSegments(body, isSpecial = true)
            } else if (baseUrl != null && baseUrl.protocolState == "file:") {
                hostState = baseUrl.hostState
                val merged = mergeRelativePath(baseUrl.pathSegments, body)
                pathSegments = resolvePathSegments(merged, isSpecial = true)
            } else {
                hostState = ""
                pathSegments = resolvePathSegments("/$slashPath", isSpecial = true)
            }
        }
    }

    private fun parseAuthorityAndRemainder(proto: String, remainder: String, special: Boolean) {
        protocolState = proto
        opaquePath = false
        val sepIdx = findFirstOf(remainder, '/', '?', '#')
        val authority = if (sepIdx < 0) remainder else remainder.substring(0, sepIdx)
        val tail = if (sepIdx < 0) "" else remainder.substring(sepIdx)

        val atIdx = authority.lastIndexOf('@')
        val hostPortPart: String
        if (atIdx >= 0) {
            val userInfo = authority.substring(0, atIdx)
            hostPortPart = authority.substring(atIdx + 1)
            val colonIdx = userInfo.indexOf(':')
            if (colonIdx >= 0) {
                usernameState = percentEncodeUserinfo(userInfo.substring(0, colonIdx))
                passwordState = percentEncodeUserinfo(userInfo.substring(colonIdx + 1))
            } else {
                usernameState = percentEncodeUserinfo(userInfo)
                passwordState = ""
            }
        } else {
            usernameState = ""
            passwordState = ""
            hostPortPart = authority
        }

        if (special && hostPortPart.isEmpty()) {
            throw invalidUrlError("$proto//$remainder")
        }

        val parsed = parseHostPort(hostPortPart, proto, allowEmpty = !special)
            ?: throw invalidUrlError("$proto//$remainder")
        hostState = parsed.first
        val defaultPort = defaultPortFor(proto)
        portState = if (parsed.second == defaultPort) null else parsed.second

        val (pathPart, queryPart, fragPart) = splitPathQueryFragment(tail)
        pathSegments = if (special || pathPart.isNotEmpty()) {
            resolvePathSegments(if (pathPart.isEmpty()) "/" else pathPart, isSpecial = special)
        } else {
            mutableListOf()
        }
        queryState = queryPart?.let { percentEncodeQuery(it, special) }
        fragmentState = fragPart?.let { percentEncodeFragment(it) }
    }

    private fun applySpecialRelative(rel: String) {
        val (pathPart, queryPart, fragPart) = splitPathQueryFragment(rel)
        val special = isSpecialScheme(protocolState)
        if (pathPart.startsWith("/")) {
            pathSegments = resolvePathSegments(pathPart, isSpecial = special)
        } else if (pathPart.isNotEmpty()) {
            val merged = mergeRelativePath(pathSegments, pathPart)
            pathSegments = resolvePathSegments(merged, isSpecial = special)
        }
        queryState = if (queryPart != null) {
            percentEncodeQuery(queryPart, special)
        } else if (pathPart.isNotEmpty()) {
            null
        } else {
            queryState
        }
        fragmentState = fragPart?.let { percentEncodeFragment(it) }
    }

    private fun copyFrom(other: URL) {
        protocolState = other.protocolState
        usernameState = other.usernameState
        passwordState = other.passwordState
        hostState = other.hostState
        portState = other.portState
        pathSegments = other.pathSegments.toMutableList()
        opaquePath = other.opaquePath
        queryState = other.queryState
        fragmentState = other.fragmentState
    }

    companion object {
        private val SPECIAL_PORTS = mapOf(
            "http:" to "80",
            "https:" to "443",
            "ws:" to "80",
            "wss:" to "443",
            "ftp:" to "21"
        )

        fun canParse(input: String, base: String? = null): Boolean =
            parse(input, base) != null

        fun parse(input: String, base: String? = null): URL? = try {
            URL(input, base)
        } catch (_: KNodeException) {
            null
        }

        private fun parseOrNull(input: String): URL? = parse(input, null)

        private fun parseBaseOrThrow(base: String): URL = URL(base, null)

        private fun invalidUrlError(input: String): KNodeException =
            KNodeException(message = "Invalid URL: $input", code = "ERR_INVALID_URL")

        private fun isSpecialScheme(proto: String): Boolean =
            proto == "http:" || proto == "https:" || proto == "ws:" ||
                proto == "wss:" || proto == "ftp:" || proto == "file:"

        private fun defaultPortFor(proto: String): String? = SPECIAL_PORTS[proto]

        private fun trimControlAndSpace(s: String): String {
            var start = 0
            var end = s.length
            while (start < end && s[start].code <= 0x20) start++
            while (end > start && s[end - 1].code <= 0x20) end--
            return s.substring(start, end)
        }

        private fun stripTabNewline(s: String): String {
            if (!s.contains('\t') && !s.contains('\r') && !s.contains('\n')) return s
            val sb = StringBuilder(s.length)
            for (ch in s) {
                if (ch != '\t' && ch != '\r' && ch != '\n') sb.append(ch)
            }
            return sb.toString()
        }

        private fun findScheme(input: String): String? {
            if (input.isEmpty() || !input[0].isAsciiLetter()) return null
            for (i in 1 until input.length) {
                val ch = input[i]
                if (ch == ':') return input.substring(0, i)
                if (!ch.isAsciiLetter() && !ch.isDigit() && ch != '+' && ch != '-' && ch != '.') {
                    return null
                }
            }
            return null
        }

        private fun isValidScheme(scheme: String): Boolean {
            if (scheme.isEmpty() || !scheme[0].isAsciiLetter()) return false
            for (i in 1 until scheme.length) {
                val ch = scheme[i]
                if (!ch.isAsciiLetter() && !ch.isDigit() && ch != '+' && ch != '-' && ch != '.') return false
            }
            return true
        }

        private fun Char.isAsciiLetter(): Boolean =
            (this in 'a'..'z') || (this in 'A'..'Z')

        private fun findFirstOf(s: String, a: Char, b: Char, c: Char): Int {
            for (i in s.indices) {
                val ch = s[i]
                if (ch == a || ch == b || ch == c) return i
            }
            return -1
        }

        private fun splitQueryAndFragment(rest: String): Pair<String, String?> {
            val hashIdx = rest.indexOf('#')
            return if (hashIdx < 0) {
                rest to null
            } else {
                rest.substring(0, hashIdx) to rest.substring(hashIdx + 1)
            }
        }

        private fun splitPathQueryFragment(tail: String): Triple<String, String?, String?> {
            val qIdx = tail.indexOf('?')
            val fIdx = tail.indexOf('#')
            return when {
                qIdx < 0 && fIdx < 0 -> Triple(tail, null, null)
                qIdx >= 0 && (fIdx < 0 || qIdx < fIdx) -> {
                    val path = tail.substring(0, qIdx)
                    val afterQ = tail.substring(qIdx + 1)
                    val (q, f) = splitQueryAndFragment(afterQ)
                    Triple(path, q, f)
                }
                else -> {
                    Triple(tail.substring(0, fIdx), null, tail.substring(fIdx + 1))
                }
            }
        }

        private fun parseHostPort(hostPort: String, proto: String, allowEmpty: Boolean): Pair<String, String?>? {
            val special = isSpecialScheme(proto)
            if (hostPort.startsWith("[")) {
                val closeIdx = hostPort.indexOf(']')
                if (closeIdx < 0) return null
                val rawIpv6 = hostPort.substring(0, closeIdx + 1)
                val normalizedV6 = parseIpv6Literal(rawIpv6) ?: return null
                val afterBracket = hostPort.substring(closeIdx + 1)
                if (afterBracket.isEmpty()) return normalizedV6 to null
                if (!afterBracket.startsWith(":")) return null
                val portStr = afterBracket.substring(1)
                val validPort = if (portStr.isEmpty()) null else (parseValidPort(portStr) ?: return null)
                return normalizedV6 to validPort
            }
            val colonIdx = hostPort.lastIndexOf(':')
            if (colonIdx >= 0) {
                val rawHost = hostPort.substring(0, colonIdx)
                val rawPort = hostPort.substring(colonIdx + 1)
                val parsedHost = parseHost(rawHost, special, allowEmpty) ?: return null
                val parsedPort = if (rawPort.isEmpty()) null else (parseValidPort(rawPort) ?: return null)
                return parsedHost to parsedPort
            }
            val parsedHost = parseHost(hostPort, special, allowEmpty) ?: return null
            return parsedHost to null
        }

        private fun parseHost(rawHost: String, special: Boolean, allowEmpty: Boolean): String? {
            if (rawHost.isEmpty()) return if (allowEmpty) "" else null
            if (rawHost.startsWith("[")) {
                return if (rawHost.endsWith("]")) parseIpv6Literal(rawHost) else null
            }
            if (!special) {
                for (ch in rawHost) {
                    if (isForbiddenOpaqueHostChar(ch)) return null
                }
                return percentEncodeOpaqueHost(rawHost)
            }
            val decoded = percentDecodeUtf8(rawHost)
            val ascii = KNodeUrl.domainToASCII(decoded)
            if (ascii.isEmpty()) return null
            for (ch in ascii) {
                if (isForbiddenDomainChar(ch)) return null
            }
            if (endsInANumber(ascii)) {
                return normalizeIpv4IfApplicable(ascii)
            }
            return ascii
        }

        private fun parseValidPort(portStr: String): String? {
            if (portStr.isEmpty()) return null
            for (ch in portStr) {
                if (ch !in '0'..'9') return null
            }
            val num = portStr.toLongOrNull() ?: return null
            if (num !in 0L..65535L) return null
            return num.toString()
        }

        private fun parseIpv6Literal(bracketed: String): String? {
            val inner = bracketed.removePrefix("[").removeSuffix("]")
            if (inner.isEmpty()) return null
            val pieces = IntArray(8)
            var pieceIndex = 0
            var compressIndex: Int? = null

            val doubleColon = inner.indexOf("::")
            if (doubleColon >= 0) {
                if (inner.indexOf("::", doubleColon + 2) >= 0) return null
            }

            var pointer = 0
            if (inner.startsWith("::")) {
                pointer = 2
                compressIndex = 0
            }

            while (pointer < inner.length) {
                if (pieceIndex == 8) return null
                if (inner.startsWith(":", pointer)) {
                    if (compressIndex != null) return null
                    pointer++
                    compressIndex = pieceIndex
                    continue
                }
                var value = 0
                var seenDigits = 0
                val tokenStart = pointer
                while (pointer < inner.length && seenDigits < 4) {
                    val ch = inner[pointer]
                    val hex = hexValue(ch)
                    if (hex < 0) break
                    value = (value shl 4) or hex
                    pointer++
                    seenDigits++
                }
                if (pointer < inner.length && inner[pointer] == '.') {
                    if (seenDigits == 0) return null
                    pointer = tokenStart
                    if (pieceIndex > 6) return null
                    val ipv4Parts = inner.substring(pointer).split('.')
                    if (ipv4Parts.size != 4) return null
                    val octets = IntArray(4)
                    for (k in 0..3) {
                        val part = ipv4Parts[k]
                        if (part.isEmpty() || (part.length > 1 && part.startsWith("0"))) return null
                        val v = part.toIntOrNull() ?: return null
                        if (v !in 0..255) return null
                        octets[k] = v
                    }
                    pieces[pieceIndex++] = (octets[0] shl 8) or octets[1]
                    pieces[pieceIndex++] = (octets[2] shl 8) or octets[3]
                    pointer = inner.length
                    break
                }
                if (seenDigits == 0) return null
                pieces[pieceIndex++] = value
                if (pointer < inner.length) {
                    if (inner[pointer] != ':') return null
                    pointer++
                    if (pointer == inner.length) return null
                }
            }

            if (compressIndex != null) {
                var swaps = pieceIndex - compressIndex
                var target = 7
                while (swaps > 0) {
                    pieces[target--] = pieces[compressIndex + swaps - 1]
                    pieces[compressIndex + swaps - 1] = 0
                    swaps--
                }
            } else if (pieceIndex != 8) {
                return null
            }

            return "[${formatIpv6(pieces)}]"
        }

        private fun formatIpv6(pieces: IntArray): String {
            var bestStart = -1
            var bestLen = 0
            var curStart = -1
            var curLen = 0
            for (i in 0..7) {
                if (pieces[i] == 0) {
                    if (curStart < 0) curStart = i
                    curLen++
                } else {
                    if (curLen > bestLen) {
                        bestStart = curStart
                        bestLen = curLen
                    }
                    curStart = -1
                    curLen = 0
                }
            }
            if (curLen > bestLen) {
                bestStart = curStart
                bestLen = curLen
            }
            if (bestLen < 2) bestStart = -1

            val sb = StringBuilder()
            var ignoreZero = false
            for (i in 0..7) {
                if (ignoreZero && pieces[i] == 0) continue
                ignoreZero = false
                if (bestStart == i) {
                    sb.append("::")
                    ignoreZero = true
                    continue
                }
                sb.append(pieces[i].toString(16))
                if (i != 7 && bestStart != i + 1) sb.append(':')
            }
            return sb.toString()
        }

        private fun endsInANumber(host: String): Boolean {
            val parts = host.split('.')
            var last = parts.last()
            if (last.isEmpty()) {
                if (parts.size == 1) return false
                last = parts[parts.size - 2]
            }
            if (last.isEmpty()) return false
            if (last.all { it in '0'..'9' }) return true
            return parseIpv4Number(last) != null
        }

        private fun normalizeIpv4IfApplicable(host: String): String? {
            val parts = host.split('.')
            val cleanParts = if (parts.size > 1 && parts.last().isEmpty()) parts.dropLast(1) else parts
            if (cleanParts.isEmpty() || cleanParts.size > 4) return null
            val lastVal = parseIpv4Number(cleanParts.last()) ?: return null
            for (i in 0 until cleanParts.size - 1) {
                val n = parseIpv4Number(cleanParts[i]) ?: return null
                if (n > 255L) return null
            }
            var ip = lastVal
            val maxLast = 1L shl (8 * (5 - cleanParts.size))
            if (ip >= maxLast) return null
            var addr = 0L
            for (i in 0 until cleanParts.size - 1) {
                val partVal = parseIpv4Number(cleanParts[i])!!
                addr += partVal shl (8 * (3 - i))
            }
            addr += ip
            return "${(addr ushr 24) and 0xFF}.${(addr ushr 16) and 0xFF}.${(addr ushr 8) and 0xFF}.${addr and 0xFF}"
        }

        private fun parseIpv4Number(input: String): Long? {
            if (input.isEmpty()) return null
            return when {
                input.startsWith("0x", ignoreCase = true) -> {
                    val hex = input.substring(2)
                    if (hex.isEmpty()) 0L else hex.toLongOrNull(16)
                }
                input.startsWith("0") && input.length > 1 -> {
                    val oct = input.substring(1)
                    oct.toLongOrNull(8)
                }
                else -> input.toLongOrNull(10)
            }
        }

        private fun isForbiddenDomainChar(ch: Char): Boolean = when (ch) {
            '\u0000', '\t', '\n', '\r', ' ', '#', '/', ':', '<', '>', '?', '@', '[', '\\', ']', '^', '|' -> true
            else -> ch.code < 0x20 || ch.code >= 0x7F
        }

        private fun isForbiddenOpaqueHostChar(ch: Char): Boolean = when (ch) {
            '\u0000', '\t', '\n', '\r', ' ', '#', '/', ':', '<', '>', '?', '@', '[', '\\', ']', '^', '|' -> true
            else -> false
        }

        private fun mergeRelativePath(baseSegments: List<String>, relativePath: String): String {
            if (baseSegments.size <= 1) return "/$relativePath"
            val prefix = baseSegments.dropLast(1).joinToString("/")
            return "/$prefix/$relativePath"
        }

        private fun resolvePathSegments(path: String, isSpecial: Boolean): MutableList<String> {
            val segments = mutableListOf<String>()
            val rawParts = path.trimStart('/').split('/')
            for (raw in rawParts) {
                when {
                    raw == "." || raw == "%2e" || raw == "%2E" -> Unit
                    raw == ".." || raw.equals(".%2e", true) || raw.equals("%2e.", true) || raw.equals("%2e%2e", true) -> {
                        if (segments.isNotEmpty()) {
                            if (!(isSpecial && segments.size == 1 && isWindowsDriveLetter(segments[0]))) {
                                segments.removeAt(segments.size - 1)
                            }
                        }
                    }
                    else -> segments.add(percentEncodePathSegment(raw))
                }
            }
            if (segments.isEmpty() && isSpecial) {
                segments.add("")
            }
            return segments
        }

        private fun isWindowsDriveLetter(segment: String): Boolean =
            segment.length == 2 && segment[0].isAsciiLetter() && (segment[1] == ':' || segment[1] == '|')

        private fun isWindowsDriveLetterPrefix(s: String): Boolean =
            s.length >= 2 && s[0].isAsciiLetter() && (s[1] == ':' || s[1] == '|') &&
                (s.length == 2 || s[2] == '/' || s[2] == '\\' || s[2] == '?' || s[2] == '#')

        private fun normalizeWindowsDrivePipe(s: String): String =
            if (s.length >= 2 && s[1] == '|') "${s[0]}:${s.substring(2)}" else s

        private fun percentEncodeUserinfo(str: String): String = percentEncode(str) { b ->
            b <= 0x20 || b >= 0x7F || b == '"'.code || b == '#'.code || b == '<'.code || b == '>'.code ||
                b == '?'.code || b == '`'.code || b == '{'.code || b == '}'.code ||
                b == '/'.code || b == ':'.code || b == ';'.code || b == '='.code ||
                b == '@'.code || b == '['.code || b == '\\'.code || b == ']'.code ||
                b == '^'.code || b == '|'.code
        }

        private fun percentEncodePathSegment(str: String): String = percentEncode(str) { b ->
            b <= 0x20 || b >= 0x7F || b == '"'.code || b == '#'.code || b == '<'.code || b == '>'.code ||
                b == '?'.code || b == '`'.code || b == '{'.code || b == '}'.code
        }

        private fun percentEncodeOpaqueHost(str: String): String = percentEncode(str) { b ->
            b <= 0x20 || b >= 0x7F
        }

        private fun percentEncodeQuery(str: String, special: Boolean): String = percentEncode(str) { b ->
            b < 0x20 || b >= 0x7F || b == ' '.code || b == '"'.code || b == '#'.code ||
                b == '<'.code || b == '>'.code || (special && b == '\''.code)
        }

        private fun percentEncodeFragment(str: String): String = percentEncode(str) { b ->
            b < 0x20 || b >= 0x7F || b == ' '.code || b == '"'.code || b == '<'.code ||
                b == '>'.code || b == '`'.code
        }

        private fun percentEncodeC0AndControl(str: String): String = percentEncode(str) { b ->
            b < 0x20 || b >= 0x7F
        }

        private inline fun percentEncode(str: String, shouldEncode: (Int) -> Boolean): String {
            if (str.isEmpty()) return ""
            val bytes = str.encodeToByteArray()
            val sb = StringBuilder(bytes.size)
            for (b in bytes) {
                val c = b.toInt() and 0xFF
                if (shouldEncode(c)) {
                    sb.append('%')
                    sb.append("0123456789ABCDEF"[c ushr 4])
                    sb.append("0123456789ABCDEF"[c and 0x0F])
                } else {
                    sb.append(c.toChar())
                }
            }
            return sb.toString()
        }

        private fun percentDecodeUtf8(str: String): String {
            if (!str.contains('%')) return str
            val out = ArrayList<Byte>(str.length)
            var i = 0
            while (i < str.length) {
                val ch = str[i]
                if (ch == '%' && i + 2 < str.length) {
                    val hi = hexValue(str[i + 1])
                    val lo = hexValue(str[i + 2])
                    if (hi >= 0 && lo >= 0) {
                        out.add(((hi shl 4) or lo).toByte())
                        i += 3
                        continue
                    }
                }
                if (ch.code <= 0x7F) {
                    out.add(ch.code.toByte())
                    i++
                } else {
                    val unitLen = if (ch.isHighSurrogate() && i + 1 < str.length && str[i + 1].isLowSurrogate()) 2 else 1
                    for (b in str.substring(i, i + unitLen).encodeToByteArray()) out.add(b)
                    i += unitLen
                }
            }
            return out.toByteArray().decodeToString()
        }

        private fun hexValue(ch: Char): Int = when (ch) {
            in '0'..'9' -> ch - '0'
            in 'a'..'f' -> ch - 'a' + 10
            in 'A'..'F' -> ch - 'A' + 10
            else -> -1
        }
    }
}
