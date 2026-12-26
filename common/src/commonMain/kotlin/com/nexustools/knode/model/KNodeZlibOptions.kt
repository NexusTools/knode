package com.nexustools.knode.model

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * Compression/decompression parameters for `zlib` operations.
 */
data class KNodeZlibOptions(
    val flush: Int = KNodeZlibConstants.Z_NO_FLUSH,
    val finishFlush: Int = KNodeZlibConstants.Z_FINISH,
    val chunkSize: Int = 16384,
    val windowBits: Int = 15,
    val level: Int = KNodeZlibConstants.Z_DEFAULT_COMPRESSION,
    val memLevel: Int = 8,
    val strategy: Int = KNodeZlibConstants.Z_DEFAULT_STRATEGY,
    val dictionary: KNodeBuffer? = null,
    val params: Map<Int, Int> = emptyMap(),
    val maxOutputLength: Int? = null
)
