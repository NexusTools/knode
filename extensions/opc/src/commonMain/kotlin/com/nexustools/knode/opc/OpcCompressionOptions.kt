package com.nexustools.knode.opc

/**
 * Compression settings controlling how [OpcPackage] and [OpcZipCodec] compress individual entries.
 *
 * Defaults to [OpcCompressionAlgorithm.ZSTD] (PKZIP method `93`).
 */
data class OpcCompressionOptions(
    val algorithm: OpcCompressionAlgorithm = OpcCompressionAlgorithm.ZSTD,
    val level: Int? = null,
    val dictionary: ByteArray? = null,
    val storeExtensions: Set<String> = emptySet(),
    val perPartAlgorithm: Map<String, OpcCompressionAlgorithm> = emptyMap()
) {
    private val normalizedStoreExtensions: Set<String> = storeExtensions
        .asSequence()
        .map { it.trim().lowercase().removePrefix(".") }
        .filter { it.isNotEmpty() }
        .toSet()

    private val normalizedPerPart: Map<String, OpcCompressionAlgorithm> = buildMap(perPartAlgorithm.size) {
        for ((key, value) in perPartAlgorithm) {
            val trimmed = key.trim().replace('\\', '/')
            if (trimmed.isNotEmpty()) {
                val withSlash = if (trimmed.startsWith('/')) trimmed else "/$trimmed"
                put(withSlash, value)
            }
        }
    }

    /**
     * Resolves the effective compression algorithm for [partUri], checking [perPartAlgorithm] first,
     * then [storeExtensions], and finally falling back to [algorithm].
     */
    fun resolveAlgorithmForPart(partUri: String): OpcCompressionAlgorithm {
        val cleaned = partUri.trim().replace('\\', '/')
        val withSlash = if (cleaned.startsWith('/')) cleaned else "/$cleaned"
        normalizedPerPart[withSlash]?.let { return it }

        val lastSlash = withSlash.lastIndexOf('/')
        val fileName = if (lastSlash >= 0) withSlash.substring(lastSlash + 1) else withSlash
        val dot = fileName.lastIndexOf('.')
        if (dot > 0 && dot < fileName.length - 1) {
            val ext = fileName.substring(dot + 1).lowercase()
            if (ext in normalizedStoreExtensions) {
                return OpcCompressionAlgorithm.STORE
            }
        }
        return algorithm
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OpcCompressionOptions) return false
        if (algorithm != other.algorithm) return false
        if (level != other.level) return false
        if (!dictionary.contentEqualsNullable(other.dictionary)) return false
        if (storeExtensions != other.storeExtensions) return false
        if (perPartAlgorithm != other.perPartAlgorithm) return false
        return true
    }

    override fun hashCode(): Int {
        var result = algorithm.hashCode()
        result = 31 * result + (level ?: 0)
        result = 31 * result + (dictionary?.contentHashCode() ?: 0)
        result = 31 * result + storeExtensions.hashCode()
        result = 31 * result + perPartAlgorithm.hashCode()
        return result
    }

    private companion object {
        fun ByteArray?.contentEqualsNullable(other: ByteArray?): Boolean = when {
            this == null && other == null -> true
            this == null || other == null -> false
            else -> this.contentEquals(other)
        }
    }
}
