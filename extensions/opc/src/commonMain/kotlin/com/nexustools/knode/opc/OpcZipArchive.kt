package com.nexustools.knode.opc

/**
 * Validated, path-traversal-safe collection of [OpcZipEntry] records keyed by normalized ZIP entry path.
 */
class OpcZipArchive(entries: Iterable<OpcZipEntry> = emptyList()) {
    private val entryMap = LinkedHashMap<String, OpcZipEntry>()

    init {
        for (entry in entries) {
            put(entry)
        }
    }

    val entries: List<OpcZipEntry>
        get() = entryMap.values.toList()

    val size: Int
        get() = entryMap.size

    fun isEmpty(): Boolean = entryMap.isEmpty()

    fun paths(): List<String> = entryMap.keys.toList()

    fun contains(path: String): Boolean = entryMap.containsKey(normalizePath(path))

    fun get(path: String): OpcZipEntry? = entryMap[normalizePath(path)]

    fun require(path: String): OpcZipEntry {
        val normalized = normalizePath(path)
        return entryMap[normalized] ?: throw OpcPartNotFoundException(normalized)
    }

    fun put(entry: OpcZipEntry): OpcZipEntry {
        val normalized = normalizePath(entry.path)
        val stored = if (normalized == entry.path) entry else entry.copy(path = normalized)
        entryMap[normalized] = stored
        return stored
    }

    fun remove(path: String): Boolean = entryMap.remove(normalizePath(path)) != null

    fun clear() {
        entryMap.clear()
    }

    companion object {
        /**
         * Normalizes and strictly validates a ZIP entry path, rejecting NUL bytes, leading `/`,
         * Windows drive prefixes, empty segments, `.` segments, and `..` traversal segments.
         */
        fun normalizePath(rawPath: String): String {
            if (rawPath.indexOf('\u0000') >= 0) {
                throw OpcCorruptArchiveException("ZIP entry path contains NUL byte")
            }
            if (rawPath.isEmpty()) {
                throw OpcCorruptArchiveException("ZIP entry path must not be empty")
            }
            val unified = rawPath.replace('\\', '/')
            if (unified.startsWith('/')) {
                throw OpcCorruptArchiveException("ZIP entry path must not start with '/': $rawPath")
            }
            if (unified.endsWith('/')) {
                throw OpcCorruptArchiveException("ZIP entry path must not end with '/': $rawPath")
            }
            if (unified.length >= 2 && unified[0].isLetter() && unified[1] == ':') {
                throw OpcCorruptArchiveException("ZIP entry path must not contain a drive prefix: $rawPath")
            }
            val segments = unified.split('/')
            for (seg in segments) {
                if (seg.isEmpty() || seg == "." || seg == "..") {
                    throw OpcCorruptArchiveException("Unsafe or invalid ZIP entry path: $rawPath")
                }
            }
            return segments.joinToString("/")
        }
    }
}
