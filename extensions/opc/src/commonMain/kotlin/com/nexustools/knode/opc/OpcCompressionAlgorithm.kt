package com.nexustools.knode.opc

/**
 * Compression algorithm supported in PKZIP/OPC containers.
 *
 * [ZSTD] (`zipMethod = 93`) is the default algorithm for KNode OPC packages.
 */
enum class OpcCompressionAlgorithm(val zipMethod: Int) {
    ZSTD(zipMethod = 93),
    DEFLATE(zipMethod = 8),
    STORE(zipMethod = 0);

    companion object {
        fun fromZipMethod(zipMethod: Int): OpcCompressionAlgorithm = when (zipMethod) {
            93 -> ZSTD
            8 -> DEFLATE
            0 -> STORE
            else -> throw OpcUnsupportedCompressionException(zipMethod)
        }
    }
}
