package com.nexustools.knode.web

import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.model.KNodeParsedPath

/**
 * Pure POSIX and Win32 `node:path` implementation for browser environments.
 */
class WebPathModule private constructor(
    private val isWin32: Boolean
) : KNodePathModule {
    constructor() : this(isWin32 = false)

    override val sep: String = if (isWin32) "\\" else "/"
    override val delimiter: String = if (isWin32) ";" else ":"

    override val posix: KNodePathModule by lazy {
        if (!isWin32) this else WebPathModule(isWin32 = false)
    }

    override val win32: KNodePathModule by lazy {
        if (isWin32) this else WebPathModule(isWin32 = true)
    }

    override fun resolve(vararg paths: String): String {
        if (isWin32) return resolveWin32(paths)
        var resolvedPath = ""
        var resolvedAbsolute = false
        for (i in paths.size - 1 downTo 0) {
            val p = paths[i]
            if (p.isEmpty()) continue
            resolvedPath = if (resolvedPath.isEmpty()) p else "$p/$resolvedPath"
            if (p.startsWith("/")) {
                resolvedAbsolute = true
                break
            }
        }
        val normalized = normalizeArray(
            resolvedPath.split('/').filter { it.isNotEmpty() },
            allowAboveRoot = !resolvedAbsolute
        ).joinToString("/")
        return if (resolvedAbsolute) "/$normalized" else normalized.ifEmpty { "." }
    }

    override fun normalize(path: String): String {
        if (path.isEmpty()) return "."
        if (isWin32) return normalizeWin32(path)
        val isAbs = path.startsWith("/")
        val trailingSlash = path.endsWith("/")
        var normalized = normalizeArray(
            path.split('/').filter { it.isNotEmpty() },
            allowAboveRoot = !isAbs
        ).joinToString("/")
        if (normalized.isEmpty() && !isAbs) normalized = "."
        if (normalized.isNotEmpty() && trailingSlash && normalized != ".") {
            normalized += "/"
        }
        return if (isAbs) {
            if (normalized == "/") "/" else "/$normalized"
        } else {
            normalized
        }
    }

    override fun isAbsolute(path: String): Boolean {
        if (path.isEmpty()) return false
        return if (isWin32) {
            path.startsWith("\\") || path.startsWith("/") || hasDriveRoot(path)
        } else {
            path.startsWith("/")
        }
    }

    override fun join(vararg paths: String): String {
        val nonEmpty = paths.filter { it.isNotEmpty() }
        if (nonEmpty.isEmpty()) return "."
        return normalize(nonEmpty.joinToString(sep))
    }

    override fun relative(from: String, to: String): String {
        val fromNorm = resolve(from)
        val toNorm = resolve(to)
        if (fromNorm == toNorm) return ""
        val separator = if (isWin32) '\\' else '/'
        val fromParts = fromNorm.split(separator).filter { it.isNotEmpty() }
        val toParts = toNorm.split(separator).filter { it.isNotEmpty() }
        var same = 0
        val limit = minOf(fromParts.size, toParts.size)
        while (same < limit) {
            val eq = if (isWin32) fromParts[same].equals(toParts[same], ignoreCase = true) else fromParts[same] == toParts[same]
            if (!eq) break
            same++
        }
        val out = mutableListOf<String>()
        for (i in same until fromParts.size) out.add("..")
        for (i in same until toParts.size) out.add(toParts[i])
        return out.joinToString(sep)
    }

    override fun toNamespacedPath(path: String): String {
        if (!isWin32 || path.isEmpty()) return path
        val resolved = resolve(path)
        if (resolved.startsWith("\\\\?\\")) return resolved
        if (resolved.startsWith("\\\\")) return "\\\\?\\UNC\\${resolved.substring(2)}"
        return if (hasDriveRoot(resolved)) "\\\\?\\$resolved" else resolved
    }

    override fun dirname(path: String): String {
        if (path.isEmpty()) return "."
        val parsed = parse(path)
        val dir = parsed.dir
        return when {
            dir.isEmpty() -> "."
            else -> dir
        }
    }

    override fun basename(path: String, suffix: String?): String {
        if (path.isEmpty()) return ""
        val trimmed = trimTrailingSeparators(path)
        if (trimmed.isEmpty()) return ""
        if (isWin32 && isWin32RootOnly(trimmed)) return ""
        if (!isWin32 && trimmed == "/") return ""
        val lastSep = lastSeparatorIndex(trimmed)
        var base = if (lastSep >= 0) trimmed.substring(lastSep + 1) else trimmed
        if (suffix != null && suffix.isNotEmpty() && base.endsWith(suffix)) {
            base = base.substring(0, base.length - suffix.length)
        }
        return base
    }

    override fun extname(path: String): String {
        val base = basename(path)
        if (base.isEmpty() || base == "." || base == "..") return ""
        val dot = base.lastIndexOf('.')
        return if (dot <= 0) "" else base.substring(dot)
    }

    override fun parse(path: String): KNodeParsedPath {
        if (path.isEmpty()) return KNodeParsedPath()
        val root = extractRoot(path)
        val trimmed = trimTrailingSeparators(path)
        if (trimmed == root || (root.isNotEmpty() && trimmed.length <= root.length)) {
            return KNodeParsedPath(root = root, dir = root)
        }
        val lastSep = lastSeparatorIndex(trimmed)
        val dir = when {
            lastSep < 0 -> ""
            lastSep == 0 && !isWin32 -> "/"
            lastSep < root.length -> root
            else -> trimmed.substring(0, lastSep)
        }
        val base = if (lastSep >= 0) trimmed.substring(lastSep + 1) else trimmed
        val dot = base.lastIndexOf('.')
        val (name, ext) = if (dot <= 0) base to "" else base.substring(0, dot) to base.substring(dot)
        return KNodeParsedPath(root = root, dir = dir, base = base, ext = ext, name = name)
    }

    override fun format(pathObject: KNodeParsedPath): String {
        val dir = pathObject.dir.ifEmpty { pathObject.root }
        val base = pathObject.base.ifEmpty { "${pathObject.name}${pathObject.ext}" }
        if (dir.isEmpty()) return base
        return if (dir == pathObject.root || dir.endsWith("/") || dir.endsWith("\\")) {
            "$dir$base"
        } else {
            "$dir$sep$base"
        }
    }

    override fun matchesGlob(path: String, pattern: String): Boolean {
        val normPath = if (isWin32) path.replace('\\', '/') else path
        val normPattern = if (isWin32) pattern.replace('\\', '/') else pattern
        val regex = globToRegex(normPattern)
        return regex.matches(normPath)
    }

    private fun normalizeArray(parts: List<String>, allowAboveRoot: Boolean): List<String> {
        val stack = mutableListOf<String>()
        for (part in parts) {
            when (part) {
                ".", "" -> Unit
                ".." -> {
                    if (stack.isNotEmpty() && stack.last() != "..") {
                        stack.removeAt(stack.lastIndex)
                    } else if (allowAboveRoot) {
                        stack.add("..")
                    }
                }
                else -> stack.add(part)
            }
        }
        return stack
    }

    private fun resolveWin32(paths: Array<out String>): String {
        var resolvedDevice = ""
        var resolvedTail = ""
        var resolvedAbsolute = false
        for (i in paths.size - 1 downTo 0) {
            val raw = paths[i]
            if (raw.isEmpty()) continue
            val root = extractWin32Root(raw)
            val tail = raw.substring(root.length)
            val isAbs = root.endsWith("\\") || root.endsWith("/")
            val device = root.trimEnd('\\', '/')
            if (resolvedDevice.isNotEmpty() && device.isNotEmpty() && !resolvedDevice.equals(device, ignoreCase = true)) {
                continue
            }
            if (resolvedDevice.isEmpty() && device.isNotEmpty()) resolvedDevice = device
            resolvedTail = if (resolvedTail.isEmpty()) tail else "$tail\\$resolvedTail"
            if (isAbs) {
                resolvedAbsolute = true
                break
            }
        }
        val normTail = normalizeArray(
            resolvedTail.split('\\', '/').filter { it.isNotEmpty() },
            allowAboveRoot = !resolvedAbsolute
        ).joinToString("\\")
        return when {
            resolvedDevice.isNotEmpty() && resolvedAbsolute -> "$resolvedDevice\\$normTail"
            resolvedDevice.isNotEmpty() -> if (normTail.isEmpty()) "$resolvedDevice\\" else "$resolvedDevice\\$normTail"
            resolvedAbsolute -> "\\$normTail"
            else -> normTail.ifEmpty { "." }
        }
    }

    private fun normalizeWin32(path: String): String {
        val root = extractWin32Root(path).replace('/', '\\')
        val tail = path.substring(root.length)
        val isAbs = root.endsWith("\\")
        val trailing = path.endsWith("\\") || path.endsWith("/")
        var normTail = normalizeArray(
            tail.split('\\', '/').filter { it.isNotEmpty() },
            allowAboveRoot = !isAbs
        ).joinToString("\\")
        if (normTail.isEmpty() && root.isEmpty()) normTail = "."
        if (normTail.isNotEmpty() && trailing && normTail != ".") normTail += "\\"
        return "$root$normTail"
    }

    private fun hasDriveRoot(path: String): Boolean =
        path.length >= 2 && path[0].isLetter() && path[1] == ':'

    private fun isWin32RootOnly(path: String): Boolean =
        path == "\\" || path == "/" || (path.length == 3 && hasDriveRoot(path) && (path[2] == '\\' || path[2] == '/'))

    private fun extractRoot(path: String): String =
        if (isWin32) extractWin32Root(path) else if (path.startsWith("/")) "/" else ""

    private fun extractWin32Root(path: String): String {
        if (path.startsWith("\\\\") || path.startsWith("//")) {
            val parts = path.substring(2).split('\\', '/', limit = 3)
            return if (parts.size >= 2) "\\\\${parts[0]}\\${parts[1]}\\" else "\\"
        }
        if (hasDriveRoot(path)) {
            return if (path.length >= 3 && (path[2] == '\\' || path[2] == '/')) path.substring(0, 3) else path.substring(0, 2)
        }
        return if (path.startsWith("\\") || path.startsWith("/")) "\\" else ""
    }

    private fun trimTrailingSeparators(path: String): String {
        var end = path.length
        while (end > 1 && (path[end - 1] == '/' || (isWin32 && path[end - 1] == '\\'))) {
            if (isWin32 && end == 3 && hasDriveRoot(path)) break
            end--
        }
        return path.substring(0, end)
    }

    private fun lastSeparatorIndex(path: String): Int =
        if (isWin32) maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\')) else path.lastIndexOf('/')

    private fun globToRegex(pattern: String): Regex {
        val sb = StringBuilder("^")
        var i = 0
        while (i < pattern.length) {
            when (val ch = pattern[i]) {
                '*' -> {
                    if (i + 1 < pattern.length && pattern[i + 1] == '*') {
                        if (i + 2 < pattern.length && pattern[i + 2] == '/') {
                            sb.append("(?:.*/)?")
                            i += 3
                        } else {
                            sb.append(".*")
                            i += 2
                        }
                    } else {
                        sb.append("[^/]*")
                        i++
                    }
                }
                '?' -> { sb.append("[^/]"); i++ }
                '.', '(', ')', '+', '|', '^', '$', '@', '%', '\\' -> {
                    sb.append('\\').append(ch)
                    i++
                }
                '{' -> {
                    val close = pattern.indexOf('}', i + 1)
                    if (close > i) {
                        val alts = pattern.substring(i + 1, close).split(',')
                        sb.append("(?:")
                        sb.append(alts.joinToString("|") { Regex.escape(it) })
                        sb.append(')')
                        i = close + 1
                    } else {
                        sb.append("\\{")
                        i++
                    }
                }
                else -> { sb.append(ch); i++ }
            }
        }
        sb.append('$')
        return if (isWin32) Regex(sb.toString(), RegexOption.IGNORE_CASE) else Regex(sb.toString())
    }
}
