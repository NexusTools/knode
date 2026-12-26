package com.nexustools.knode.zlib

import com.nexustools.knode.model.KNodeZlibConstants

/**
 * Pure-Kotlin RFC 8878 Zstandard (`zstd`) compression and decompression codec with XXH64 checksums
 * and raw/formatted dictionary support.
 */
object KNodeZstdCodec {
    fun compress(
        input: ByteArray,
        level: Int = KNodeZlibConstants.ZSTD_CLEVEL_DEFAULT,
        dictionary: ByteArray? = null,
        params: Map<Int, Int> = emptyMap()
    ): ByteArray = ZstdEncoder.compress(
        input = input,
        level = level,
        dictionary = dictionary,
        params = params
    )

    fun decompress(
        input: ByteArray,
        dictionary: ByteArray? = null,
        params: Map<Int, Int> = emptyMap(),
        maxOutputLength: Int? = null
    ): ByteArray = ZstdDecoder.decompress(
        input = input,
        dictionary = dictionary,
        params = params,
        maxOutputLength = maxOutputLength
    )

    fun xxHash64(
        data: ByteArray,
        offset: Int = 0,
        length: Int = data.size - offset,
        seed: ULong = 0UL
    ): ULong {
        if (offset < 0 || length < 0 || offset + length > data.size) {
            throw ZstdError.parameterOutOfBound("xxHash64 slice out of bounds: offset=$offset, length=$length, size=${data.size}")
        }
        return ZstdXxHash64.hash64(data, offset, length, seed)
    }
}
