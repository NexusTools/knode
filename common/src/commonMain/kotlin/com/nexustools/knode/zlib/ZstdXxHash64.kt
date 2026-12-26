package com.nexustools.knode.zlib

/**
 * Pure-Kotlin XXH64 hash implementation (seed = 0 default) for RFC 8878 Zstandard content checksums.
 */
internal object ZstdXxHash64 {
    private const val PRIME64_1: ULong = 0x9E3779B185EBCA87UL
    private const val PRIME64_2: ULong = 0xC2B2AE3D27D4EB4FUL
    private const val PRIME64_3: ULong = 0x165667B19E3779F9UL
    private const val PRIME64_4: ULong = 0x85EBCA77C2B2AE63UL
    private const val PRIME64_5: ULong = 0x27D4EB2F165667C5UL

    fun hash64(
        data: ByteArray,
        offset: Int = 0,
        length: Int = data.size - offset,
        seed: ULong = 0UL
    ): ULong {
        var pos = offset
        val end = offset + length
        var h64: ULong

        if (length >= 32) {
            val limit = end - 32
            var v1 = seed + PRIME64_1 + PRIME64_2
            var v2 = seed + PRIME64_2
            var v3 = seed
            var v4 = seed - PRIME64_1
            while (pos <= limit) {
                v1 = round(v1, readU64LE(data, pos))
                v2 = round(v2, readU64LE(data, pos + 8))
                v3 = round(v3, readU64LE(data, pos + 16))
                v4 = round(v4, readU64LE(data, pos + 24))
                pos += 32
            }
            h64 = rotl(v1, 1) + rotl(v2, 7) + rotl(v3, 12) + rotl(v4, 18)
            h64 = mergeRound(h64, v1)
            h64 = mergeRound(h64, v2)
            h64 = mergeRound(h64, v3)
            h64 = mergeRound(h64, v4)
        } else {
            h64 = seed + PRIME64_5
        }

        h64 += length.toULong()

        while (pos + 8 <= end) {
            val k1 = round(0UL, readU64LE(data, pos))
            h64 = h64 xor k1
            h64 = rotl(h64, 27) * PRIME64_1 + PRIME64_4
            pos += 8
        }

        if (pos + 4 <= end) {
            h64 = h64 xor (readU32LE(data, pos) * PRIME64_1)
            h64 = rotl(h64, 23) * PRIME64_2 + PRIME64_3
            pos += 4
        }

        while (pos < end) {
            val b = (data[pos++].toInt() and 0xFF).toULong()
            h64 = h64 xor (b * PRIME64_5)
            h64 = rotl(h64, 11) * PRIME64_1
        }

        h64 = h64 xor (h64 shr 33)
        h64 *= PRIME64_2
        h64 = h64 xor (h64 shr 29)
        h64 *= PRIME64_3
        h64 = h64 xor (h64 shr 32)
        return h64
    }

    fun checksum32(
        data: ByteArray,
        offset: Int = 0,
        length: Int = data.size - offset
    ): Int = (hash64(data, offset, length, seed = 0UL) and 0xFFFFFFFFUL).toInt()

    private fun round(acc: ULong, input: ULong): ULong =
        rotl(acc + input * PRIME64_2, 31) * PRIME64_1

    private fun mergeRound(acc: ULong, v: ULong): ULong {
        val merged = acc xor round(0UL, v)
        return merged * PRIME64_1 + PRIME64_4
    }

    private fun rotl(value: ULong, bits: Int): ULong =
        (value shl bits) or (value shr (64 - bits))

    private fun readU32LE(data: ByteArray, offset: Int): ULong =
        ((data[offset].toInt() and 0xFF).toULong()) or
            (((data[offset + 1].toInt() and 0xFF).toULong()) shl 8) or
            (((data[offset + 2].toInt() and 0xFF).toULong()) shl 16) or
            (((data[offset + 3].toInt() and 0xFF).toULong()) shl 24)

    private fun readU64LE(data: ByteArray, offset: Int): ULong =
        readU32LE(data, offset) or (readU32LE(data, offset + 4) shl 32)
}
