package com.nexustools.knode.opc

/**
 * Validated, normalized ECMA-376 OPC part URI (always beginning with `/`, e.g. `"/canvas/document.xml"`).
 */
class OpcPartUri private constructor(val value: String) : Comparable<OpcPartUri> {
    val directory: String
        get() {
            val idx = value.lastIndexOf('/')
            return if (idx <= 0) "/" else value.substring(0, idx)
        }

    val fileName: String
        get() {
            val idx = value.lastIndexOf('/')
            return if (idx < 0) value else value.substring(idx + 1)
        }

    val extension: String
        get() {
            val name = fileName
            val dot = name.lastIndexOf('.')
            return if (dot > 0 && dot < name.length - 1) name.substring(dot + 1).lowercase() else ""
        }

    fun toZipPath(): String = value.removePrefix("/")

    fun relsPartUri(): OpcPartUri {
        val dir = directory
        val prefix = if (dir == "/") "" else dir
        return parse("$prefix/_rels/$fileName.rels")
    }

    fun isContentTypesPart(): Boolean = value.equals(CONTENT_TYPES_PATH, ignoreCase = true)

    fun isRelationshipsPart(): Boolean = sourcePartUriFromRels(value) != null || value == PACKAGE_RELS_PATH

    override fun compareTo(other: OpcPartUri): Int = value.compareTo(other.value)

    override fun equals(other: Any?): Boolean = other is OpcPartUri && value == other.value

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = value

    companion object {
        const val CONTENT_TYPES_PATH: String = "/[Content_Types].xml"
        const val PACKAGE_RELS_PATH: String = "/_rels/.rels"

        val CONTENT_TYPES: OpcPartUri = OpcPartUri(CONTENT_TYPES_PATH)
        val PACKAGE_RELS: OpcPartUri = OpcPartUri(PACKAGE_RELS_PATH)

        fun parse(rawUri: String): OpcPartUri {
            val normalized = normalize(rawUri)
            return OpcPartUri(normalized)
        }

        fun normalize(rawUri: String): String {
            if (rawUri.indexOf('\u0000') >= 0) {
                throw OpcCorruptArchiveException("OPC part URI contains NUL byte")
            }
            val trimmed = rawUri.trim()
            if (trimmed.isEmpty()) {
                throw OpcCorruptArchiveException("OPC part URI must not be empty")
            }
            if (trimmed.contains('?') || trimmed.contains('#')) {
                throw OpcCorruptArchiveException("OPC part URI must not contain query or fragment: $rawUri")
            }
            val unified = trimmed.replace('\\', '/')
            val stripped = unified.removePrefix("/")
            if (stripped.isEmpty()) {
                throw OpcCorruptArchiveException("OPC part URI must not be root '/': $rawUri")
            }
            if (stripped.endsWith('/')) {
                throw OpcCorruptArchiveException("OPC part URI must not end with '/': $rawUri")
            }
            if (stripped.length >= 2 && stripped[0].isLetter() && stripped[1] == ':') {
                throw OpcCorruptArchiveException("OPC part URI must not contain a drive prefix: $rawUri")
            }
            val segments = stripped.split('/')
            for (seg in segments) {
                if (seg.isEmpty() || seg == "." || seg == "..") {
                    throw OpcCorruptArchiveException("Unsafe or invalid OPC part URI: $rawUri")
                }
            }
            return "/${segments.joinToString("/")}"
        }

        /**
         * If [rawPath] represents a part-scoped `.rels` file (`/<dir>/_rels/<name>.rels`), returns
         * the normalized source [OpcPartUri] (`/<dir>/<name>`). Returns `null` for package-level
         * `/_rels/.rels` or non-`.rels` paths.
         */
        fun sourcePartUriFromRels(rawPath: String): OpcPartUri? {
            val norm = normalize(rawPath)
            if (norm == PACKAGE_RELS_PATH) return null
            if (!norm.endsWith(".rels")) return null
            val lastSlash = norm.lastIndexOf('/')
            val relsFile = norm.substring(lastSlash + 1)
            val parentDir = if (lastSlash <= 0) "" else norm.substring(0, lastSlash)
            if (!parentDir.endsWith("/_rels")) return null
            val ownerDir = parentDir.removeSuffix("/_rels")
            val sourceFileName = relsFile.removeSuffix(".rels")
            if (sourceFileName.isEmpty() || sourceFileName == ".rels") return null
            val sourcePath = if (ownerDir.isEmpty()) "/$sourceFileName" else "$ownerDir/$sourceFileName"
            return parse(sourcePath)
        }
    }
}
