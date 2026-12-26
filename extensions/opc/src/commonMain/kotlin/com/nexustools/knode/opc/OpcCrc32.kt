package com.nexustools.knode.opc

/**
 * Standard IEEE 802.3 CRC-32 (`0xEDB88320`) checksum implementation for PKZIP entries.
 */
object OpcCrc32 {
    private val TABLE: UIntArray = UIntArray(256) { index ->
        var c = index.toUInt()
        repeat(8) {
            c = if ((c and 1u) != 0u) (0xEDB88320u xor (c shr 1)) else (c shr 1)
        }
        c
    }

    fun compute(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): UInt =
        update(0u, data, offset, length)

    fun update(initialCrc: UInt, data: ByteArray, offset: Int = 0, length: Int = data.size - offset): UInt {
        if (offset < 0 || length < 0 || offset + length > data.size) {
            throw OpcException(
                message = "CRC-32 slice out of bounds: offset=$offset, length=$length, size=${data.size}",
                code = "ERR_OPC_OUT_OF_RANGE"
            )
        }
        var crc = initialCrc.inv()
        val end = offset + length
        for (i in offset until end) {
            val idx = ((crc xor (data[i].toUInt() and 0xFFu)) and 0xFFu).toInt()
            crc = (crc shr 8) xor TABLE[idx]
        }
        return crc.inv()
    }
}
