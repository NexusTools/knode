package com.nexustools.knode.modules.path

import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.runtime.KNodeProcess

/**
 * Pure Kotlin Win32 `path` implementation following Node.js `path.win32` semantics.
 */
internal object Win32PathEngine : FastPathEngine {
    override val sep: String = "\\"
    override val delimiter: String = ";"
    override val posix: KNodePathModule
        get() = PosixPathEngine
    override val win32: KNodePathModule
        get() = this

    private fun isPathSeparator(ch: Char): Boolean = ch == '/' || ch == '\\'

    private fun isWindowsDeviceRoot(ch: Char): Boolean =
        (ch in 'A'..'Z') || (ch in 'a'..'z')

    override fun resolve(vararg paths: String): String {
        var resolvedDevice = ""
        var resolvedTail = ""
        var resolvedAbsolute = false

        var i = paths.size - 1
        while (i >= -1) {
            val path: String
            if (i >= 0) {
                path = paths[i]
            } else if (resolvedDevice.isEmpty()) {
                path = KNodeProcess.cwd()
            } else {
                val envDrive = KNodeProcess.env["=$resolvedDevice"]
                path = if (envDrive == null || !envDrive.slice(0 until minOf(2, envDrive.length)).equals(resolvedDevice, ignoreCase = true)) {
                    KNodeProcess.cwd()
                } else {
                    envDrive
                }
                if (path.isEmpty() || (path.length >= 2 && !path.substring(0, 2).equals(resolvedDevice, ignoreCase = true) && !isPathSeparator(path[2]))) {
                    // resolved to root of drive
                }
            }
            i--

            if (path.isEmpty()) continue
            val len = path.length
            var rootEnd = 0
            var device = ""
            var isAbsolute = false
            val code0 = path[0]

            if (len == 1) {
                if (isPathSeparator(code0)) {
                    rootEnd = 1
                    isAbsolute = true
                }
            } else if (isPathSeparator(code0)) {
                isAbsolute = true
                if (isPathSeparator(path[1])) {
                    var j = 2
                    var last = j
                    while (j < len && !isPathSeparator(path[j])) j++
                    if (j < len && j != last) {
                        val firstPart = path.substring(last, j)
                        last = j
                        while (j < len && isPathSeparator(path[j])) j++
                        if (j < len && j != last) {
                            last = j
                            while (j < len && !isPathSeparator(path[j])) j++
                            if (j == len || j != last) {
                                device = "\\\\$firstPart\\${path.substring(last, j)}"
                                rootEnd = j
                            }
                        }
                    }
                } else {
                    rootEnd = 1
                }
            } else if (isWindowsDeviceRoot(code0) && path[1] == ':') {
                device = path.substring(0, 2)
                rootEnd = 2
                if (len > 2 && isPathSeparator(path[2])) {
                    isAbsolute = true
                    rootEnd = 3
                }
            }

            if (device.isNotEmpty()) {
                if (resolvedDevice.isNotEmpty()) {
                    if (!device.equals(resolvedDevice, ignoreCase = true)) continue
                } else {
                    resolvedDevice = device
                }
            }

            if (resolvedAbsolute) {
                if (resolvedDevice.isNotEmpty()) break
            } else {
                resolvedTail = "${path.substring(rootEnd)}\\$resolvedTail"
                resolvedAbsolute = isAbsolute
                if (isAbsolute && resolvedDevice.isNotEmpty()) break
            }
        }

        resolvedTail = PosixPathEngine.normalizeString(
            path = resolvedTail,
            allowAboveRoot = !resolvedAbsolute,
            separator = "\\",
            isPathSeparator = ::isPathSeparator
        )

        return if (resolvedAbsolute) {
            "$resolvedDevice\\$resolvedTail"
        } else {
            val combined = "$resolvedDevice$resolvedTail"
            combined.ifEmpty { "." }
        }
    }

    override fun normalize(path: String): String {
        val len = path.length
        if (len == 0) return "."
        var rootEnd = 0
        var device: String? = null
        var isAbsolute = false
        val code0 = path[0]

        if (len == 1) {
            return if (code0 == '/') "\\" else path
        }
        if (isPathSeparator(code0)) {
            isAbsolute = true
            if (isPathSeparator(path[1])) {
                var j = 2
                var last = j
                while (j < len && !isPathSeparator(path[j])) j++
                if (j < len && j != last) {
                    val firstPart = path.substring(last, j)
                    last = j
                    while (j < len && isPathSeparator(path[j])) j++
                    if (j < len && j != last) {
                        last = j
                        while (j < len && !isPathSeparator(path[j])) j++
                        if (j == len) {
                            return "\\\\$firstPart\\${path.substring(last)}\\"
                        }
                        if (j != last) {
                            device = "\\\\$firstPart\\${path.substring(last, j)}"
                            rootEnd = j
                        }
                    }
                }
            } else {
                rootEnd = 1
            }
        } else if (isWindowsDeviceRoot(code0) && path[1] == ':') {
            device = path.substring(0, 2)
            rootEnd = 2
            if (len > 2 && isPathSeparator(path[2])) {
                isAbsolute = true
                rootEnd = 3
            }
        }

        var tail = if (rootEnd < len) {
            PosixPathEngine.normalizeString(
                path = path.substring(rootEnd),
                allowAboveRoot = !isAbsolute,
                separator = "\\",
                isPathSeparator = ::isPathSeparator
            )
        } else {
            ""
        }
        if (tail.isEmpty() && !isAbsolute) tail = "."
        if (tail.isNotEmpty() && isPathSeparator(path[len - 1])) tail = "$tail\\"
        if (device == null) {
            return if (isAbsolute) "\\$tail" else tail
        }
        return if (isAbsolute) "$device\\$tail" else "$device$tail"
    }

    override fun isAbsolute(path: String): Boolean {
        val len = path.length
        if (len == 0) return false
        val code0 = path[0]
        return isPathSeparator(code0) ||
            (len > 2 && isWindowsDeviceRoot(code0) && path[1] == ':' && isPathSeparator(path[2]))
    }

    override fun join(a: String, b: String): String = when {
        a.isEmpty() && b.isEmpty() -> "."
        a.isEmpty() -> finalizeJoin(b, b)
        b.isEmpty() -> finalizeJoin(a, a)
        else -> finalizeJoin("$a\\$b", a)
    }

    override fun join(a: String, b: String, c: String): String {
        val sb = StringBuilder(a.length + b.length + c.length + 2)
        var firstPart: String? = null
        if (a.isNotEmpty()) {
            sb.append(a)
            firstPart = a
        }
        if (b.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append('\\') else firstPart = b
            sb.append(b)
        }
        if (c.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append('\\') else firstPart = c
            sb.append(c)
        }
        if (firstPart == null) return "."
        return finalizeJoin(sb.toString(), firstPart)
    }

    override fun join(vararg paths: String): String {
        if (paths.isEmpty()) return "."
        var joined: String? = null
        var firstPart: String? = null
        for (arg in paths) {
            if (arg.isNotEmpty()) {
                if (joined == null) {
                    joined = arg
                    firstPart = arg
                } else {
                    joined = "$joined\\$arg"
                }
            }
        }
        if (joined == null) return "."
        return finalizeJoin(joined, firstPart ?: "")
    }

    private fun finalizeJoin(initialJoined: String, firstPart: String): String {
        var joined = initialJoined
        var needsReplace = true
        var slashCount = 0
        if (firstPart.isNotEmpty() && isPathSeparator(firstPart[0])) {
            slashCount++
            if (firstPart.length > 1 && isPathSeparator(firstPart[1])) {
                slashCount++
                if (firstPart.length > 2) {
                    if (isPathSeparator(firstPart[2])) slashCount++ else needsReplace = false
                }
            }
        }
        if (needsReplace) {
            while (slashCount < joined.length && isPathSeparator(joined[slashCount])) {
                slashCount++
            }
            if (slashCount >= 2) {
                joined = "\\${joined.substring(slashCount)}"
            }
        }
        return normalize(joined)
    }

    override fun relative(from: String, to: String): String {
        if (from == to) return ""
        val fromOrig = resolve(from)
        val toOrig = resolve(to)
        if (fromOrig == toOrig) return ""
        val fromLower = fromOrig.lowercase()
        val toLower = toOrig.lowercase()
        if (fromLower == toLower) return ""

        var fromStart = 0
        while (fromStart < fromLower.length && fromLower[fromStart] == '\\') fromStart++
        var fromEnd = fromLower.length
        while (fromEnd - 1 > fromStart && fromLower[fromEnd - 1] == '\\') fromEnd--
        val fromLen = fromEnd - fromStart

        var toStart = 0
        while (toStart < toLower.length && toLower[toStart] == '\\') toStart++
        var toEnd = toLower.length
        while (toEnd - 1 > toStart && toLower[toEnd - 1] == '\\') toEnd--
        val toLen = toEnd - toStart

        val length = minOf(fromLen, toLen)
        var lastCommonSep = -1
        var i = 0
        while (i < length) {
            val fromCode = fromLower[fromStart + i]
            if (fromCode != toLower[toStart + i]) break
            if (fromCode == '\\') lastCommonSep = i
            i++
        }
        if (i != length) {
            if (lastCommonSep == -1) return toOrig
        } else {
            if (toLen > length) {
                if (toLower[toStart + i] == '\\') {
                    return toOrig.substring(toStart + i + 1)
                }
                if (i == 2) {
                    return toOrig.substring(toStart + i)
                }
            }
            if (fromLen > length) {
                if (fromLower[fromStart + i] == '\\') {
                    lastCommonSep = i
                } else if (i == 2) {
                    lastCommonSep = 3
                }
            }
            if (lastCommonSep == -1) lastCommonSep = 0
        }

        val out = StringBuilder()
        var j = fromStart + lastCommonSep + 1
        while (j <= fromEnd) {
            if (j == fromEnd || fromLower[j] == '\\') {
                if (out.isEmpty()) out.append("..") else out.append("\\..")
            }
            j++
        }

        val outStr = out.toString()
        val toTailStart = toStart + lastCommonSep
        if (outStr.isNotEmpty() && toLen > 0) {
            return "$outStr${toOrig.substring(toTailStart, toEnd)}"
        }
        if (outStr.isNotEmpty()) return outStr
        var adjustedToStart = toTailStart
        if (toOrig.getOrNull(adjustedToStart) == '\\') adjustedToStart++
        return if (adjustedToStart < toEnd) toOrig.substring(adjustedToStart, toEnd) else ""
    }

    override fun toNamespacedPath(path: String): String {
        if (path.isEmpty()) return path
        val resolvedPath = resolve(path)
        if (resolvedPath.length <= 2) return path
        if (resolvedPath[0] == '\\') {
            if (resolvedPath[1] == '\\') {
                val c2 = resolvedPath[2]
                if (c2 != '?' && c2 != '.') {
                    return "\\\\?\\UNC\\${resolvedPath.substring(2)}"
                }
            }
        } else if (isWindowsDeviceRoot(resolvedPath[0]) && resolvedPath[1] == ':' && resolvedPath[2] == '\\') {
            return "\\\\?\\$resolvedPath"
        }
        return path
    }

    override fun dirname(path: String): String {
        val len = path.length
        if (len == 0) return "."
        var rootEnd = -1
        var offset = 0
        val code0 = path[0]
        if (len == 1) {
            return if (isPathSeparator(code0)) path else "."
        }
        if (isPathSeparator(code0)) {
            offset = 1
            rootEnd = 1
            if (isPathSeparator(path[1])) {
                var j = 2
                var last = j
                while (j < len && !isPathSeparator(path[j])) j++
                if (j < len && j != last) {
                    last = j
                    while (j < len && isPathSeparator(path[j])) j++
                    if (j < len && j != last) {
                        last = j
                        while (j < len && !isPathSeparator(path[j])) j++
                        if (j == len) return path
                        if (j != last) {
                            offset = j + 1
                            rootEnd = j + 1
                        }
                    }
                }
            }
        } else if (isWindowsDeviceRoot(code0) && path[1] == ':') {
            rootEnd = if (len > 2 && isPathSeparator(path[2])) 3 else 2
            offset = rootEnd
        }

        var end = -1
        var matchedSlash = true
        for (i in len - 1 downTo offset) {
            if (isPathSeparator(path[i])) {
                if (!matchedSlash) {
                    end = i
                    break
                }
            } else {
                matchedSlash = false
            }
        }
        if (end == -1) {
            return if (rootEnd == -1) "." else path.substring(0, rootEnd)
        }
        return path.substring(0, end)
    }

    override fun basename(path: String, suffix: String?): String {
        var start = 0
        var end = -1
        var matchedSlash = true
        if (path.length >= 2 && isWindowsDeviceRoot(path[0]) && path[1] == ':') {
            start = 2
        }
        for (i in path.length - 1 downTo start) {
            if (isPathSeparator(path[i])) {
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
        var start = 0
        var startDot = -1
        var startPart = 0
        var end = -1
        var matchedSlash = true
        var preDotState = 0
        if (path.length >= 2 && path[1] == ':' && isWindowsDeviceRoot(path[0])) {
            start = 2
            startPart = 2
        }
        for (i in path.length - 1 downTo start) {
            val ch = path[i]
            if (isPathSeparator(ch)) {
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
                if (startDot == -1) startDot = i else if (preDotState != 1) preDotState = 1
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
        val len = path.length
        if (len == 0) return KNodeParsedPath()
        var rootEnd = 0
        val code0 = path[0]
        if (len == 1) {
            return if (isPathSeparator(code0)) {
                KNodeParsedPath(root = path, dir = path)
            } else {
                KNodeParsedPath(base = path, name = path)
            }
        }
        if (isPathSeparator(code0)) {
            rootEnd = 1
            if (isPathSeparator(path[1])) {
                var j = 2
                var last = j
                while (j < len && !isPathSeparator(path[j])) j++
                if (j < len && j != last) {
                    last = j
                    while (j < len && isPathSeparator(path[j])) j++
                    if (j < len && j != last) {
                        last = j
                        while (j < len && !isPathSeparator(path[j])) j++
                        if (j == len) {
                            rootEnd = j
                        } else if (j != last) {
                            rootEnd = j + 1
                        }
                    }
                }
            }
        } else if (isWindowsDeviceRoot(code0) && path[1] == ':') {
            if (len == 2) {
                return KNodeParsedPath(root = path, dir = path)
            }
            rootEnd = 2
            if (isPathSeparator(path[2])) {
                if (len == 3) {
                    return KNodeParsedPath(root = path, dir = path)
                }
                rootEnd = 3
            }
        }

        val root = if (rootEnd > 0) path.substring(0, rootEnd) else ""
        var startDot = -1
        var startPart = rootEnd
        var end = -1
        var matchedSlash = true
        var preDotState = 0
        var i = len - 1
        while (i >= rootEnd) {
            val ch = path[i]
            if (isPathSeparator(ch)) {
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
                if (startDot == -1) startDot = i else if (preDotState != 1) preDotState = 1
            } else if (startDot != -1) {
                preDotState = -1
            }
            i--
        }

        val base = if (end == -1) "" else path.substring(startPart, end)
        val name: String
        val ext: String
        if (end == -1) {
            name = ""
            ext = ""
        } else if (startDot == -1 ||
            preDotState == 0 ||
            (preDotState == 1 && startDot == end - 1 && startDot == startPart + 1)
        ) {
            name = path.substring(startPart, end)
            ext = ""
        } else {
            name = path.substring(startPart, startDot)
            ext = path.substring(startDot, end)
        }

        val dir = when {
            startPart > 0 && startPart != rootEnd -> path.substring(0, startPart - 1)
            else -> root
        }
        return KNodeParsedPath(root = root, dir = dir, base = base, ext = ext, name = name)
    }

    override fun format(pathObject: KNodeParsedPath): String {
        val dir = pathObject.dir.ifEmpty { pathObject.root }
        val base = pathObject.base.ifEmpty { pathObject.name + pathObject.ext }
        if (dir.isEmpty()) return base
        return if (dir == pathObject.root) "$dir$base" else "$dir\\$base"
    }

    override fun matchesGlob(path: String, pattern: String): Boolean =
        PathGlobMatcher.matches(path, pattern, windows = true)
}
