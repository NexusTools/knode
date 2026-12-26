package com.nexustools.knode.ast.registry

internal object AstRegistryKeyNormalizer {
    fun normalizeId(id: String): String = id.trim().lowercase()

    fun normalizeExtension(extension: String): String =
        extension.trim().removePrefix(".").lowercase()

    fun normalizeMimeType(mimeType: String): String =
        mimeType.substringBefore(';').trim().lowercase()

    fun extractFileName(path: String): String {
        val trimmed = path.trim()
        val lastSlash = trimmed.lastIndexOf('/')
        val lastBackslash = trimmed.lastIndexOf('\\')
        val sep = maxOf(lastSlash, lastBackslash)
        return if (sep >= 0) trimmed.substring(sep + 1) else trimmed
    }

    fun extractExtensionFromFileName(fileName: String): String? {
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0 || dot >= fileName.length - 1) return null
        return normalizeExtension(fileName.substring(dot + 1))
    }
}
