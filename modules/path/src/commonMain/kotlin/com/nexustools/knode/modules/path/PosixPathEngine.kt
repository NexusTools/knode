package com.nexustools.knode.modules.path

import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.runtime.KNodeProcess

/**
 * Pure Kotlin POSIX `path` implementation following Node.js `path.posix` semantics.
 */
internal object PosixPathEngine : FastPathEngine {
    override val sep: String = "/"
    override val delimiter: String = ":"
    override val posix: KNodePathModule
        get() = this
    override val win32: KNodePathModule
        get() = Win32PathEngine

    override fun resolve(vararg paths: String): String {
        var resolvedPath = ""
        var resolvedAbsolute = false

        var i = paths.size - 1
        while (i >= -1 && !resolvedAbsolute) {
            val path = if (i >= 0) {
                paths[i]
            } else {
                normalizeCwdForPosix()
            }
            i--
            if (path.isEmpty()) continue
            resolvedPath = "$path/$resolvedPath"
            resolvedAbsolute = path.startsWith('/')
        }

        val normalized = normalizeString(
            path = resolvedPath,
            allowAboveRoot = !resolvedAbsolute,
            separator = "/",
            isPathSeparator = { it == '/' }
        )

        return if (resolvedAbsolute) {
            "/$normalized"
        } else {
            normalized.ifEmpty { "." }
        }
    }

    override fun normalize(path: String): String {
        if (path.isEmpty()) return "."
        val isAbs = path.startsWith('/')
        val trailingSep = path.endsWith('/')
        var out = normalizeString(
            path = path,
            allowAboveRoot = !isAbs,
            separator = "/",
            isPathSeparator = { it == '/' }
        )
        if (out.isEmpty()) {
            if (isAbs) return "/"
            return if (trailingSep) "./" else "."
        }
        if (trailingSep) {
            out = "$out/"
        }
        return if (isAbs) "/$out" else out
    }

    override fun isAbsolute(path: String): Boolean = path.startsWith('/')

    override fun join(a: String, b: String): String = when {
        a.isEmpty() && b.isEmpty() -> "."
        a.isEmpty() -> normalize(b)
        b.isEmpty() -> normalize(a)
        else -> normalize("$a/$b")
    }

    override fun join(a: String, b: String, c: String): String {
        val sb = StringBuilder(a.length + b.length + c.length + 2)
        if (a.isNotEmpty()) sb.append(a)
        if (b.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append('/')
            sb.append(b)
        }
        if (c.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append('/')
            sb.append(c)
        }
        return if (sb.isEmpty()) "." else normalize(sb.toString())
    }

    override fun join(vararg paths: String): String {
        if (paths.isEmpty()) return "."
        val sb = StringBuilder()
        for (part in paths) {
            if (part.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append('/')
                sb.append(part)
            }
        }
        val joined = sb.toString()
        return if (joined.isEmpty()) "." else normalize(joined)
    }

    override fun relative(from: String, to: String): String {
        if (from == to) return ""
        val resolvedFrom = resolve(from)
        val resolvedTo = resolve(to)
        if (resolvedFrom == resolvedTo) return ""

        val fromStart = 1
        val fromEnd = resolvedFrom.length
        val fromLen = fromEnd - fromStart

        val toStart = 1
        val toLen = resolvedTo.length - toStart

        val length = minOf(fromLen, toLen)
        var lastCommonSep = -1
        var i = 0
        while (i < length) {
            val fromCode = resolvedFrom[fromStart + i]
            if (fromCode != resolvedTo[toStart + i]) break
            if (fromCode == '/') lastCommonSep = i
            i++
        }
        if (i == length) {
            if (toLen > length) {
                if (resolvedTo[toStart + i] == '/') {
                    return resolvedTo.substring(toStart + i + 1)
                }
                if (i == 0) {
                    return resolvedTo.substring(toStart + i)
                }
            } else if (fromLen > length) {
                if (resolvedFrom[fromStart + i] == '/') {
                    lastCommonSep = i
                } else if (i == 0) {
                    lastCommonSep = 0
                }
            }
        }

        val out = StringBuilder()
        var j = fromStart + lastCommonSep + 1
        while (j <= fromEnd) {
            if (j == fromEnd || resolvedFrom[j] == '/') {
                if (out.isEmpty()) {
                    out.append("..")
                } else {
                    out.append("/..")
                }
            }
            j++
        }

        val toTailStart = toStart + lastCommonSep
        return out.toString() + resolvedTo.substring(toTailStart)
    }

    override fun toNamespacedPath(path: String): String = path

    override fun dirname(path: String): String {
        if (path.isEmpty()) return "."
        val hasRoot = path[0] == '/'
        var end = -1
        var matchedSlash = true
        for (i in path.length - 1 downTo 1) {
            if (path[i] == '/') {
                if (!matchedSlash) {
                    end = i
                    break
                }
            } else {
                matchedSlash = false
            }
        }
        if (end == -1) return if (hasRoot) "/" else "."
        if (hasRoot && end == 1) return "//"
        return path.substring(0, end)
    }

    override fun basename(path: String, suffix: String?): String {
        if (path.isEmpty()) return ""
        var start = 0
        var end = -1
        var matchedSlash = true
        for (i in path.length - 1 downTo 0) {
            if (path[i] == '/') {
                if (!matchedSlash) {
                    start = i + 1
                    break
                }
            } else if (end == -1) {
                matchedSlash = false
                end = i + 1
            }
        }
        if (end == -1) return ""
        val base = path.substring(start, end)
        if (suffix != null && suffix.isNotEmpty() && base.endsWith(suffix)) {
            return base.substring(0, base.length - suffix.length)
        }
        return base
    }

    override fun extname(path: String): String {
        var startDot = -1
        var startPart = 0
        var end = -1
        var matchedSlash = true
        var preDotState = 0
        for (i in path.length - 1 downTo 0) {
            val ch = path[i]
            if (ch == '/') {
                if (!matchedSlash) {
                    startPart = i + 1
                    break
                }
                continue
            }
            if (end == -1) {
                matchedSlash = false
                end = i + 1
            }
            if (ch == '.') {
                if (startDot == -1) {
                    startDot = i
                } else if (preDotState != 1) {
                    preDotState = 1
                }
            } else if (startDot != -1) {
                preDotState = -1
            }
        }
        if (startDot == -1 ||
            end == -1 ||
            preDotState == 0 ||
            (preDotState == 1 && startDot == end - 1 && startDot == startPart + 1)
        ) {
            return ""
        }
        return path.substring(startDot, end)
    }

    override fun parse(path: String): KNodeParsedPath {
        if (path.isEmpty()) return KNodeParsedPath()
        val isAbsolute = path[0] == '/'
        val startOffset = if (isAbsolute) 1 else 0
        val root = if (isAbsolute) "/" else ""

        var startDot = -1
        var startPart = 0
        var end = -1
        var matchedSlash = true
        var preDotState = 0
        var i = path.length - 1
        while (i >= startOffset) {
            val ch = path[i]
            if (ch == '/') {
                if (!matchedSlash) {
                    startPart = i + 1
                    break
                }
                i--
                continue
            }
            if (end == -1) {
                matchedSlash = false
                end = i + 1
            }
            if (ch == '.') {
                if (startDot == -1) {
                    startDot = i
                } else if (preDotState != 1) {
                    preDotState = 1
                }
            } else if (startDot != -1) {
                preDotState = -1
            }
            i--
        }

        val base = if (end == -1) "" else {
            val start = if (startPart == 0 && isAbsolute) 1 else startPart
            path.substring(start, end)
        }
        val name: String
        val ext: String
        if (end == -1) {
            name = ""
            ext = ""
        } else if (startDot == -1 ||
            preDotState == 0 ||
            (preDotState == 1 && startDot == end - 1 && startDot == startPart + 1)
        ) {
            val start = if (startPart == 0 && isAbsolute) 1 else startPart
            name = path.substring(start, end)
            ext = ""
        } else {
            val start = if (startPart == 0 && isAbsolute) 1 else startPart
            name = path.substring(start, startDot)
            ext = path.substring(startDot, end)
        }

        val dir = when {
            startPart > 0 -> path.substring(0, startPart - 1).ifEmpty { root }
            isAbsolute -> "/"
            else -> ""
        }

        return KNodeParsedPath(root = root, dir = dir, base = base, ext = ext, name = name)
    }

    override fun format(pathObject: KNodeParsedPath): String {
        val dir = pathObject.dir.ifEmpty { pathObject.root }
        val base = pathObject.base.ifEmpty { pathObject.name + pathObject.ext }
        if (dir.isEmpty()) return base
        return if (dir == pathObject.root) "$dir$base" else "$dir/$base"
    }

    override fun matchesGlob(path: String, pattern: String): Boolean =
        PathGlobMatcher.matches(path, pattern, windows = false)

    private fun normalizeCwdForPosix(): String {
        val cwd = KNodeProcess.cwd()
        return if (KNodeProcess.platform == "win32") cwd.replace('\\', '/') else cwd
    }

    internal fun normalizeString(
        path: String,
        allowAboveRoot: Boolean,
        separator: String,
        isPathSeparator: (Char) -> Boolean
    ): String {
        var res = ""
        var lastSegmentLength = 0
        var lastSlash = -1
        var dots = 0
        var ch = '\u0000'
        for (i in 0..path.length) {
            if (i < path.length) {
                ch = path[i]
            } else if (isPathSeparator(ch)) {
                break
            } else {
                ch = '/'
            }

            if (isPathSeparator(ch)) {
                if (lastSlash == i - 1 || dots == 1) {
                    // no-op
                } else if (dots == 2) {
                    if (res.length < 2 || lastSegmentLength != 2 || res[res.length - 1] != '.' || res[res.length - 2] != '.') {
                        if (res.length > 2) {
                            val lastSlashIndex = res.lastIndexOf(separator)
                            if (lastSlashIndex == -1) {
                                res = ""
                                lastSegmentLength = 0
                            } else {
                                res = res.substring(0, lastSlashIndex)
                                lastSegmentLength = res.length - 1 - res.lastIndexOf(separator)
                            }
                            lastSlash = i
                            dots = 0
                            continue
                        } else if (res.isNotEmpty()) {
                            res = ""
                            lastSegmentLength = 0
                            lastSlash = i
                            dots = 0
                            continue
                        }
                    }
                    if (allowAboveRoot) {
                        res = if (res.isEmpty()) ".." else "$res${separator}.."
                        lastSegmentLength = 2
                    }
                } else {
                    val segment = path.substring(lastSlash + 1, i)
                    if (res.isNotEmpty()) {
                        res = "$res$separator$segment"
                    } else {
                        res = segment
                    }
                    lastSegmentLength = i - lastSlash - 1
                }
                lastSlash = i
                dots = 0
            } else if (ch == '.' && dots != -1) {
                dots++
            } else {
                dots = -1
            }
        }
        return res
    }
}
