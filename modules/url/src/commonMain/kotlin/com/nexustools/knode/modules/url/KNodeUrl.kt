package com.nexustools.knode.modules.url

import com.nexustools.knode.api.KNodeUrlModule
import com.nexustools.knode.api.KNodeUrlObject
import com.nexustools.knode.api.KNodeUrlSearchParams
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.modules.punycode.KNodePunycode
import com.nexustools.knode.runtime.KNodeProcess

/**
 * Built-in `node:url` module implementation supporting WHATWG `URL`/`URLSearchParams`,
 * `fileURLToPath`/`pathToFileURL`, legacy `parse`/`format`/`resolve`, and IDNA `domainToASCII`/`domainToUnicode`.
 */
object KNodeUrl : KNodeUrlModule {
    override fun parseUrl(input: String, base: String?): KNodeUrlObject = URL(input, base)

    override fun createSearchParams(init: String): KNodeUrlSearchParams = URLSearchParams(init)

    override fun format(url: KNodeUrlObject): String = url.href

    fun format(url: LegacyUrlObject): String {
        val proto = url.protocol?.let { p ->
            val lower = p.lowercase()
            if (lower.endsWith(":")) lower else "$lower:"
        }.orEmpty()
        val authPart = url.auth?.takeIf { it.isNotEmpty() }?.let { "$it@" }.orEmpty()
        val hostPart = when {
            !url.host.isNullOrEmpty() -> url.host
            !url.hostname.isNullOrEmpty() -> {
                val h = if (url.hostname.contains(':') && !url.hostname.startsWith("[")) {
                    "[${url.hostname}]"
                } else {
                    url.hostname
                }
                if (!url.port.isNullOrEmpty()) "$h:${url.port}" else h
            }
            else -> ""
        }
        val slashes = url.slashes == true || (proto.isNotEmpty() && hostPart.isNotEmpty())
        val pathnamePart = url.pathname.orEmpty()
        val searchPart = when {
            !url.search.isNullOrEmpty() -> if (url.search.startsWith("?")) url.search else "?${url.search}"
            url.query is Map<*, *> -> {
                val encoded = url.query.entries.joinToString("&") { (k, v) ->
                    val ek = URLSearchParams.encodeFormComponent(k?.toString().orEmpty())
                    val ev = URLSearchParams.encodeFormComponent(v?.toString().orEmpty())
                    "$ek=$ev"
                }
                if (encoded.isEmpty()) "" else "?$encoded"
            }
            url.query is String && url.query.isNotEmpty() -> "?${url.query}"
            else -> ""
        }
        val hashPart = url.hash?.takeIf { it.isNotEmpty() }?.let {
            if (it.startsWith("#")) it else "#$it"
        }.orEmpty()

        return buildString {
            append(proto)
            if (slashes) {
                append("//")
                append(authPart)
                append(hostPart)
            }
            append(pathnamePart)
            append(searchPart)
            append(hashPart)
        }
    }

    fun parse(
        urlString: String,
        parseQueryString: Boolean = false,
        slashesDenoteHost: Boolean = false
    ): LegacyUrlObject {
        val trimmed = urlString.trim()
        val hashIdx = trimmed.indexOf('#')
        val hash = if (hashIdx >= 0) trimmed.substring(hashIdx) else null
        val beforeHash = if (hashIdx >= 0) trimmed.substring(0, hashIdx) else trimmed

        val queryIdx = beforeHash.indexOf('?')
        val search = if (queryIdx >= 0) beforeHash.substring(queryIdx) else null
        val rawQuery = if (queryIdx >= 0) beforeHash.substring(queryIdx + 1) else null
        val beforeQuery = if (queryIdx >= 0) beforeHash.substring(0, queryIdx) else beforeHash

        var rest = beforeQuery
        var protocol: String? = null
        val colonIdx = rest.indexOf(':')
        if (colonIdx > 0) {
            val candidate = rest.substring(0, colonIdx)
            if (isSchemeToken(candidate)) {
                protocol = "${candidate.lowercase()}:"
                rest = rest.substring(colonIdx + 1)
            }
        }

        val hasSlashes = rest.startsWith("//")
        var slashes: Boolean? = null
        var auth: String? = null
        var host: String? = null
        var hostname: String? = null
        var port: String? = null
        val pathname: String?

        if (hasSlashes && (protocol != null || slashesDenoteHost)) {
            slashes = true
            val afterSlashes = rest.substring(2)
            val slashIdx = afterSlashes.indexOf('/')
            val authority = if (slashIdx < 0) afterSlashes else afterSlashes.substring(0, slashIdx)
            pathname = if (slashIdx < 0) "/" else afterSlashes.substring(slashIdx)

            val atIdx = authority.lastIndexOf('@')
            val hostPort = if (atIdx >= 0) {
                auth = authority.substring(0, atIdx)
                authority.substring(atIdx + 1)
            } else {
                authority
            }
            host = hostPort
            if (hostPort.startsWith("[")) {
                val close = hostPort.indexOf(']')
                if (close >= 0) {
                    hostname = hostPort.substring(1, close)
                    if (close + 1 < hostPort.length && hostPort[close + 1] == ':') {
                        port = hostPort.substring(close + 2)
                    }
                } else {
                    hostname = hostPort
                }
            } else {
                val pColon = hostPort.lastIndexOf(':')
                if (pColon >= 0) {
                    hostname = hostPort.substring(0, pColon)
                    port = hostPort.substring(pColon + 1)
                } else {
                    hostname = hostPort
                }
            }
        } else {
            pathname = rest.ifEmpty { null }
        }

        val path = when {
            pathname != null && search != null -> "$pathname$search"
            pathname != null -> pathname
            search != null -> search
            else -> null
        }

        val queryObj: Any? = if (parseQueryString) {
            val map = linkedMapOf<String, String>()
            if (!rawQuery.isNullOrEmpty()) {
                for (pair in rawQuery.split('&')) {
                    if (pair.isEmpty()) continue
                    val eq = pair.indexOf('=')
                    val k = URLSearchParams.decodeFormComponent(if (eq >= 0) pair.substring(0, eq) else pair)
                    val v = URLSearchParams.decodeFormComponent(if (eq >= 0) pair.substring(eq + 1) else "")
                    map[k] = v
                }
            }
            map
        } else {
            rawQuery
        }

        val obj = LegacyUrlObject(
            protocol = protocol,
            slashes = slashes,
            auth = auth,
            host = host,
            port = port,
            hostname = hostname,
            hash = hash,
            search = search,
            query = queryObj,
            pathname = pathname,
            path = path,
            href = null
        )
        return obj.copy(href = format(obj))
    }

    fun resolve(from: String, to: String): String {
        val base = URL.parse(from)
        if (base != null) {
            return URL(to, base.href).href
        }
        val syntheticBase = "http://knode.local/${from.trimStart('/')}"
        val resolved = URL(to, syntheticBase)
        return if (resolved.host == "knode.local") {
            "${resolved.pathname}${resolved.search}${resolved.hash}"
        } else {
            resolved.href
        }
    }

    override fun fileURLToPath(url: String): String =
        fileURLToPath(URL(url), FileUrlPathOptions())

    fun fileURLToPath(url: String, options: FileUrlPathOptions): String =
        fileURLToPath(URL(url), options)

    fun fileURLToPath(url: URL, options: FileUrlPathOptions = FileUrlPathOptions()): String {
        if (url.protocol != "file:") {
            throw KNodeException(
                message = "The URL must be of scheme file",
                code = "ERR_INVALID_URL_SCHEME"
            )
        }
        val isWindows = options.windows ?: (KNodeProcess.platform == "win32")
        return if (isWindows) fileUrlToWindowsPath(url) else fileUrlToPosixPath(url)
    }

    override fun pathToFileURL(path: String): KNodeUrlObject =
        pathToFileURL(path, FileUrlPathOptions())

    fun pathToFileURL(path: String, options: FileUrlPathOptions): URL {
        val isWindows = options.windows ?: (KNodeProcess.platform == "win32")
        return if (isWindows) windowsPathToFileUrl(path) else posixPathToFileUrl(path)
    }

    override fun domainToASCII(domain: String): String {
        if (domain.isEmpty()) return ""
        val labels = domain.split('.')
        val out = ArrayList<String>(labels.size)
        for (i in labels.indices) {
            val label = labels[i]
            if (label.isEmpty()) {
                if (i == labels.lastIndex && i > 0) {
                    out.add("")
                    continue
                }
                return ""
            }
            val lower = label.lowercase()
            val encoded = try {
                KNodePunycode.toASCII(lower)
            } catch (_: KNodeException) {
                return ""
            }
            if (encoded.length > 63 || encoded.startsWith("--", startIndex = 2) && !encoded.startsWith("xn--")) {
                return ""
            }
            out.add(encoded)
        }
        return out.joinToString(".")
    }

    override fun domainToUnicode(domain: String): String {
        if (domain.isEmpty()) return ""
        return try {
            KNodePunycode.toUnicode(domain)
        } catch (_: KNodeException) {
            ""
        }
    }

    private fun fileUrlToWindowsPath(url: URL): String {
        var pathname = url.pathname
        if (pathname.contains("%2F", ignoreCase = true) || pathname.contains("%5C", ignoreCase = true)) {
            throw KNodeException(
                message = "File URL path must not include encoded \\ or / characters",
                code = "ERR_INVALID_FILE_URL_PATH"
            )
        }
        pathname = pathname.replace('/', '\\')
        pathname = percentDecodePath(pathname)
        if (url.hostname.isNotEmpty()) {
            return "\\\\${domainToUnicode(url.hostname)}$pathname"
        }
        if (pathname.length < 3) {
            throw KNodeException(
                message = "File URL path must be absolute",
                code = "ERR_INVALID_FILE_URL_PATH"
            )
        }
        val drive = pathname[1]
        val colon = pathname[2]
        if (!drive.isLetter() || colon != ':') {
            throw KNodeException(
                message = "File URL path must be absolute",
                code = "ERR_INVALID_FILE_URL_PATH"
            )
        }
        return pathname.substring(1)
    }

    private fun fileUrlToPosixPath(url: URL): String {
        if (url.hostname.isNotEmpty()) {
            throw KNodeException(
                message = "File URL host must be \"localhost\" or empty on POSIX",
                code = "ERR_INVALID_FILE_URL_HOST"
            )
        }
        val pathname = url.pathname
        if (pathname.contains("%2F", ignoreCase = true)) {
            throw KNodeException(
                message = "File URL path must not include encoded / characters",
                code = "ERR_INVALID_FILE_URL_PATH"
            )
        }
        return percentDecodePath(pathname)
    }

    private fun windowsPathToFileUrl(path: String): URL {
        val resolved = resolveWindowsPathForFileUrl(path)
        if (resolved.startsWith("\\\\")) {
            val rest = resolved.substring(2)
            val sepIdx = rest.indexOf('\\')
            if (sepIdx <= 0) {
                throw KNodeException("Invalid UNC path: $path", code = "ERR_INVALID_ARG_VALUE")
            }
            val host = rest.substring(0, sepIdx)
            val tail = rest.substring(sepIdx).replace('\\', '/')
            val encodedTail = encodeFileUrlChars(tail)
            return URL("file://${domainToASCII(host)}$encodedTail")
        }
        val normalized = "/" + resolved.replace('\\', '/')
        return URL("file://${encodeFileUrlChars(normalized)}")
    }

    private fun posixPathToFileUrl(path: String): URL {
        val base = if (path.startsWith("/")) path else "${KNodeProcess.cwd().trimEnd('/')}/$path"
        val normalized = normalizePosixSegments(base)
        return URL("file://${encodeFileUrlChars(normalized)}")
    }

    private fun resolveWindowsPathForFileUrl(path: String): String {
        val trimmed = path.replace('/', '\\')
        if (trimmed.startsWith("\\\\")) return trimmed
        if (trimmed.length >= 2 && trimmed[0].isLetter() && trimmed[1] == ':') {
            val suffix = if (trimmed.length == 2) "\\" else trimmed.substring(2)
            val norm = normalizeWindowsSegments(suffix)
            return "${trimmed[0]}:$norm"
        }
        val cwd = KNodeProcess.cwd().replace('/', '\\').trimEnd('\\')
        return "$cwd\\${trimmed.trimStart('\\')}"
    }

    private fun normalizePosixSegments(path: String): String {
        val segments = mutableListOf<String>()
        for (part in path.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.size - 1)
                else -> segments.add(part)
            }
        }
        val joined = "/" + segments.joinToString("/")
        return if (path.endsWith("/") && joined != "/") "$joined/" else joined
    }

    private fun normalizeWindowsSegments(path: String): String {
        val segments = mutableListOf<String>()
        for (part in path.split('\\')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.size - 1)
                else -> segments.add(part)
            }
        }
        val joined = "\\" + segments.joinToString("\\")
        return if (path.endsWith("\\") && joined != "\\") "$joined\\" else joined
    }

    private fun encodeFileUrlChars(path: String): String = buildString(path.length) {
        val bytes = path.encodeToByteArray()
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            if (c == '%'.code || c == '#'.code || c == '?'.code || c == '\n'.code || c == '\r'.code ||
                c == '\t'.code || c == '\\'.code || c == ' '.code || c < 0x20 || c >= 0x7F
            ) {
                append('%')
                append("0123456789ABCDEF"[c ushr 4])
                append("0123456789ABCDEF"[c and 0x0F])
            } else {
                append(c.toChar())
            }
        }
    }

    private fun percentDecodePath(str: String): String {
        val out = ArrayList<Byte>(str.length)
        var i = 0
        while (i < str.length) {
            val ch = str[i]
            if (ch == '%' && i + 2 < str.length) {
                val hi = hexDigit(str[i + 1])
                val lo = hexDigit(str[i + 2])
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

    private fun hexDigit(ch: Char): Int = when (ch) {
        in '0'..'9' -> ch - '0'
        in 'a'..'f' -> ch - 'a' + 10
        in 'A'..'F' -> ch - 'A' + 10
        else -> -1
    }

    private fun isSchemeToken(s: String): Boolean {
        if (s.isEmpty() || !((s[0] in 'a'..'z') || (s[0] in 'A'..'Z'))) return false
        for (i in 1 until s.length) {
            val c = s[i]
            if (!(c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '+' || c == '-' || c == '.')) {
                return false
            }
        }
        return true
    }
}
