package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeByteOrder

/**
 * Byte endianness order for multi-byte primitive read and write operations across
 * [ByteBuffer], [ReadableByteBuffer], [WritableByteBuffer], [BinaryJson], and [BinaryPlist].
 */
enum class ByteOrder {
    LITTLE_ENDIAN,
    BIG_ENDIAN;

    /**
     * Converts this codec endianness to [KNodeByteOrder].
     */
    fun toKNodeByteOrder(): KNodeByteOrder = when (this) {
        LITTLE_ENDIAN -> KNodeByteOrder.LITTLE_ENDIAN
        BIG_ENDIAN -> KNodeByteOrder.BIG_ENDIAN
    }

    companion object {
        /**
         * Converts a [KNodeByteOrder] to its corresponding [ByteOrder].
         */
        fun fromKNodeByteOrder(order: KNodeByteOrder): ByteOrder = when (order) {
            KNodeByteOrder.LITTLE_ENDIAN -> LITTLE_ENDIAN
            KNodeByteOrder.BIG_ENDIAN -> BIG_ENDIAN
        }
    }
}
