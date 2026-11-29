package com.nexustools.knode.model

/**
 * Standard zlib flush, strategy, and compression level constants.
 */
object KNodeZlibConstants {
    const val Z_NO_FLUSH: Int = 0
    const val Z_PARTIAL_FLUSH: Int = 1
    const val Z_SYNC_FLUSH: Int = 2
    const val Z_FULL_FLUSH: Int = 3
    const val Z_FINISH: Int = 4
    const val Z_BLOCK: Int = 5

    const val Z_NO_COMPRESSION: Int = 0
    const val Z_BEST_SPEED: Int = 1
    const val Z_BEST_COMPRESSION: Int = 9
    const val Z_DEFAULT_COMPRESSION: Int = -1

    const val Z_FILTERED: Int = 1
    const val Z_HUFFMAN_ONLY: Int = 2
    const val Z_RLE: Int = 3
    const val Z_FIXED: Int = 4
    const val Z_DEFAULT_STRATEGY: Int = 0
}
