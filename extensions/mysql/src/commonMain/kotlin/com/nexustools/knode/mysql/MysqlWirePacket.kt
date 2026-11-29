package com.nexustools.knode.mysql

/**
 * Represents a reassembled MySQL protocol payload paired with its 8-bit packet sequence number.
 */
class MysqlWirePacket(
    val sequenceId: Int,
    val payload: ByteArray
) {
    val size: Int get() = payload.size

    fun headerByte(index: Int = 0): Int =
        if (index in payload.indices) payload[index].toInt() and 0xFF else -1

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MysqlWirePacket) return false
        return sequenceId == other.sequenceId && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int = 31 * sequenceId + payload.contentHashCode()

    override fun toString(): String = "MysqlWirePacket(seq=$sequenceId, bytes=${payload.size})"
}
