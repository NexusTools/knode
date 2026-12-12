package com.nexustools.knode.webrtc

/**
 * Genuine RFC 4960 / RFC 3758 / RFC 8831 / RFC 8832 SCTP packet, chunk, CRC-32C (Castagnoli),
 * and WebRTC Data Channel Establishment Protocol (DCEP) codec.
 */
object SctpAssociationCodec {
    const val COMMON_HEADER_SIZE: Int = 12

    const val CHUNK_DATA: Int = 0x00
    const val CHUNK_INIT: Int = 0x01
    const val CHUNK_INIT_ACK: Int = 0x02
    const val CHUNK_SACK: Int = 0x03
    const val CHUNK_HEARTBEAT: Int = 0x04
    const val CHUNK_HEARTBEAT_ACK: Int = 0x05
    const val CHUNK_ABORT: Int = 0x06
    const val CHUNK_SHUTDOWN: Int = 0x07
    const val CHUNK_SHUTDOWN_ACK: Int = 0x08
    const val CHUNK_COOKIE_ECHO: Int = 0x0A
    const val CHUNK_COOKIE_ACK: Int = 0x0B
    const val CHUNK_SHUTDOWN_COMPLETE: Int = 0x0E
    const val CHUNK_FORWARD_TSN: Int = 0xC0

    const val DATA_FLAG_END: Int = 0x01
    const val DATA_FLAG_BEGIN: Int = 0x02
    const val DATA_FLAG_UNORDERED: Int = 0x04

    const val PPID_DCEP: Long = 50L
    const val PPID_STRING: Long = 51L
    const val PPID_BINARY: Long = 53L
    const val PPID_STRING_EMPTY: Long = 56L
    const val PPID_BINARY_EMPTY: Long = 57L

    const val DCEP_DATA_CHANNEL_ACK: Int = 0x02
    const val DCEP_DATA_CHANNEL_OPEN: Int = 0x03

    const val PARAM_STATE_COOKIE: Int = 0x0007

    private val CRC32C_TABLE = IntArray(256) { i ->
        var c = i
        repeat(8) {
            c = if ((c and 1) != 0) (0x82F63B78.toInt() xor (c ushr 1)) else (c ushr 1)
        }
        c
    }

    fun crc32c(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        var crc = 0xFFFFFFFF.toInt()
        for (i in offset until offset + length) {
            val idx = (crc xor (data[i].toInt() and 0xFF)) and 0xFF
            crc = (crc ushr 8) xor CRC32C_TABLE[idx]
        }
        return crc.inv()
    }

    fun encodePacket(
        sourcePort: Int,
        destinationPort: Int,
        verificationTag: Long,
        chunks: List<SctpChunk>
    ): ByteArray {
        var bodySize = 0
        for (c in chunks) {
            val chunkLen = 4 + c.value.size
            bodySize += (chunkLen + 3) and 0x7FFF_FFFC
        }
        val out = ByteArray(COMMON_HEADER_SIZE + bodySize)
        writeUInt16Be(out, 0, sourcePort)
        writeUInt16Be(out, 2, destinationPort)
        writeUInt32Be(out, 4, verificationTag)
        // Bytes 8..11 remain zero during CRC-32C calculation

        var pos = COMMON_HEADER_SIZE
        for (c in chunks) {
            val chunkLen = 4 + c.value.size
            out[pos] = c.type.toByte()
            out[pos + 1] = c.flags.toByte()
            writeUInt16Be(out, pos + 2, chunkLen)
            c.value.copyInto(out, pos + 4)
            pos += (chunkLen + 3) and 0x7FFF_FFFC
        }

        val csum = crc32c(out)
        writeUInt32Le(out, 8, csum.toLong() and 0xFFFFFFFFL)
        return out
    }

    fun decodePacket(data: ByteArray): SctpPacket? {
        if (data.size < COMMON_HEADER_SIZE) return null
        val srcPort = readUInt16Be(data, 0)
        val dstPort = readUInt16Be(data, 2)
        val vtag = readUInt32Be(data, 4)
        val receivedCsum = readUInt32Le(data, 8)

        val copy = data.copyOf()
        copy[8] = 0
        copy[9] = 0
        copy[10] = 0
        copy[11] = 0
        val expectedCsum = crc32c(copy).toLong() and 0xFFFFFFFFL
        val checksumValid = (receivedCsum == expectedCsum)

        val chunks = ArrayList<SctpChunk>()
        var pos = COMMON_HEADER_SIZE
        while (pos + 4 <= data.size) {
            val type = data[pos].toInt() and 0xFF
            val flags = data[pos + 1].toInt() and 0xFF
            val chunkLen = readUInt16Be(data, pos + 2)
            if (chunkLen < 4 || pos + chunkLen > data.size) return null
            val valBytes = data.copyOfRange(pos + 4, pos + chunkLen)
            chunks.add(SctpChunk(type = type, flags = flags, value = valBytes))
            val padded = (chunkLen + 3) and 0x7FFF_FFFC
            if (padded <= 0) break
            pos += padded
        }
        return SctpPacket(
            sourcePort = srcPort,
            destinationPort = dstPort,
            verificationTag = vtag,
            checksumValid = checksumValid,
            chunks = chunks
        )
    }

    fun buildInitChunk(
        initiateTag: Long,
        advertisedRwnd: Long,
        outboundStreams: Int,
        inboundStreams: Int,
        initialTsn: Long
    ): SctpChunk {
        val buf = ByteArray(16)
        writeUInt32Be(buf, 0, initiateTag)
        writeUInt32Be(buf, 4, advertisedRwnd)
        writeUInt16Be(buf, 8, outboundStreams)
        writeUInt16Be(buf, 10, inboundStreams)
        writeUInt32Be(buf, 12, initialTsn)
        return SctpChunk(CHUNK_INIT, 0, buf)
    }

    fun parseInitFields(chunkValue: ByteArray): InitFields? {
        if (chunkValue.size < 16) return null
        return InitFields(
            initiateTag = readUInt32Be(chunkValue, 0),
            advertisedRwnd = readUInt32Be(chunkValue, 4),
            outboundStreams = readUInt16Be(chunkValue, 8),
            inboundStreams = readUInt16Be(chunkValue, 10),
            initialTsn = readUInt32Be(chunkValue, 12)
        )
    }

    fun buildInitAckChunk(
        initiateTag: Long,
        advertisedRwnd: Long,
        outboundStreams: Int,
        inboundStreams: Int,
        initialTsn: Long,
        stateCookie: ByteArray
    ): SctpChunk {
        val paramHeader = 4
        val paddedParam = (paramHeader + stateCookie.size + 3) and 0x7FFF_FFFC
        val buf = ByteArray(16 + paddedParam)
        writeUInt32Be(buf, 0, initiateTag)
        writeUInt32Be(buf, 4, advertisedRwnd)
        writeUInt16Be(buf, 8, outboundStreams)
        writeUInt16Be(buf, 10, inboundStreams)
        writeUInt32Be(buf, 12, initialTsn)
        writeUInt16Be(buf, 16, PARAM_STATE_COOKIE)
        writeUInt16Be(buf, 18, paramHeader + stateCookie.size)
        stateCookie.copyInto(buf, 20)
        return SctpChunk(CHUNK_INIT_ACK, 0, buf)
    }

    fun extractStateCookieFromInitAck(chunkValue: ByteArray): ByteArray? {
        var pos = 16
        while (pos + 4 <= chunkValue.size) {
            val pType = readUInt16Be(chunkValue, pos)
            val pLen = readUInt16Be(chunkValue, pos + 2)
            if (pLen < 4 || pos + pLen > chunkValue.size) return null
            if (pType == PARAM_STATE_COOKIE) {
                return chunkValue.copyOfRange(pos + 4, pos + pLen)
            }
            pos += (pLen + 3) and 0x7FFF_FFFC
        }
        return null
    }

    fun buildCookieEchoChunk(cookie: ByteArray): SctpChunk =
        SctpChunk(CHUNK_COOKIE_ECHO, 0, cookie.copyOf())

    fun buildCookieAckChunk(): SctpChunk =
        SctpChunk(CHUNK_COOKIE_ACK, 0, ByteArray(0))

    fun buildSackChunk(cumulativeTsnAck: Long, advertisedRwnd: Long): SctpChunk {
        val buf = ByteArray(12)
        writeUInt32Be(buf, 0, cumulativeTsnAck)
        writeUInt32Be(buf, 4, advertisedRwnd)
        writeUInt16Be(buf, 8, 0) // number of gap ack blocks
        writeUInt16Be(buf, 10, 0) // number of duplicate TSNs
        return SctpChunk(CHUNK_SACK, 0, buf)
    }

    fun parseSackCumulativeTsnAck(chunkValue: ByteArray): Long? =
        if (chunkValue.size >= 12) readUInt32Be(chunkValue, 0) else null

    fun buildShutdownChunk(cumulativeTsnAck: Long): SctpChunk {
        val buf = ByteArray(4)
        writeUInt32Be(buf, 0, cumulativeTsnAck)
        return SctpChunk(CHUNK_SHUTDOWN, 0, buf)
    }

    fun buildShutdownAckChunk(): SctpChunk = SctpChunk(CHUNK_SHUTDOWN_ACK, 0, ByteArray(0))

    fun buildShutdownCompleteChunk(): SctpChunk = SctpChunk(CHUNK_SHUTDOWN_COMPLETE, 0, ByteArray(0))

    fun buildForwardTsnChunk(newCumulativeTsn: Long): SctpChunk {
        val buf = ByteArray(4)
        writeUInt32Be(buf, 0, newCumulativeTsn)
        return SctpChunk(CHUNK_FORWARD_TSN, 0, buf)
    }

    fun buildDataChunk(
        tsn: Long,
        streamId: Int,
        streamSequence: Int,
        ppid: Long,
        userData: ByteArray,
        unordered: Boolean = false,
        beginning: Boolean = true,
        ending: Boolean = true
    ): SctpChunk {
        var flags = 0
        if (ending) flags = flags or DATA_FLAG_END
        if (beginning) flags = flags or DATA_FLAG_BEGIN
        if (unordered) flags = flags or DATA_FLAG_UNORDERED
        val buf = ByteArray(12 + userData.size)
        writeUInt32Be(buf, 0, tsn)
        writeUInt16Be(buf, 4, streamId)
        writeUInt16Be(buf, 6, streamSequence)
        writeUInt32Be(buf, 8, ppid)
        userData.copyInto(buf, 12)
        return SctpChunk(CHUNK_DATA, flags, buf)
    }

    fun parseDataChunk(chunk: SctpChunk): SctpDataPayload? {
        if (chunk.type != CHUNK_DATA || chunk.value.size < 12) return null
        val v = chunk.value
        return SctpDataPayload(
            tsn = readUInt32Be(v, 0),
            streamId = readUInt16Be(v, 4),
            streamSequence = readUInt16Be(v, 6),
            ppid = readUInt32Be(v, 8),
            unordered = (chunk.flags and DATA_FLAG_UNORDERED) != 0,
            beginning = (chunk.flags and DATA_FLAG_BEGIN) != 0,
            ending = (chunk.flags and DATA_FLAG_END) != 0,
            userData = v.copyOfRange(12, v.size)
        )
    }

    fun encodeDcepOpen(
        label: String,
        protocol: String,
        ordered: Boolean,
        maxPacketLifeTime: Int?,
        maxRetransmits: Int?,
        priority: Int = 256
    ): ByteArray {
        val channelType = when {
            maxRetransmits != null -> if (ordered) 0x01 else 0x81
            maxPacketLifeTime != null -> if (ordered) 0x02 else 0x82
            else -> if (ordered) 0x00 else 0x80
        }
        val reliability = maxRetransmits ?: maxPacketLifeTime ?: 0
        val labelBytes = label.encodeToByteArray()
        val protoBytes = protocol.encodeToByteArray()
        val out = ByteArray(12 + labelBytes.size + protoBytes.size)
        out[0] = DCEP_DATA_CHANNEL_OPEN.toByte()
        out[1] = channelType.toByte()
        writeUInt16Be(out, 2, priority)
        writeUInt32Be(out, 4, reliability.toLong() and 0xFFFFFFFFL)
        writeUInt16Be(out, 8, labelBytes.size)
        writeUInt16Be(out, 10, protoBytes.size)
        labelBytes.copyInto(out, 12)
        protoBytes.copyInto(out, 12 + labelBytes.size)
        return out
    }

    fun decodeDcepOpen(bytes: ByteArray): DcepOpenMessage? {
        if (bytes.size < 12 || (bytes[0].toInt() and 0xFF) != DCEP_DATA_CHANNEL_OPEN) return null
        val channelType = bytes[1].toInt() and 0xFF
        val ordered = (channelType and 0x80) == 0
        val baseType = channelType and 0x7F
        val reliability = readUInt32Be(bytes, 4).toInt()
        val maxRetransmits = if (baseType == 0x01) reliability else null
        val maxPacketLifeTime = if (baseType == 0x02) reliability else null
        val labelLen = readUInt16Be(bytes, 8)
        val protoLen = readUInt16Be(bytes, 10)
        if (12 + labelLen + protoLen > bytes.size) return null
        val label = bytes.copyOfRange(12, 12 + labelLen).decodeToString()
        val proto = bytes.copyOfRange(12 + labelLen, 12 + labelLen + protoLen).decodeToString()
        return DcepOpenMessage(
            label = label,
            protocol = proto,
            ordered = ordered,
            maxPacketLifeTime = maxPacketLifeTime,
            maxRetransmits = maxRetransmits
        )
    }

    fun encodeDcepAck(): ByteArray = byteArrayOf(DCEP_DATA_CHANNEL_ACK.toByte())

    fun isDcepAck(bytes: ByteArray): Boolean =
        bytes.isNotEmpty() && (bytes[0].toInt() and 0xFF) == DCEP_DATA_CHANNEL_ACK

    data class InitFields(
        val initiateTag: Long,
        val advertisedRwnd: Long,
        val outboundStreams: Int,
        val inboundStreams: Int,
        val initialTsn: Long
    )

    data class DcepOpenMessage(
        val label: String,
        val protocol: String,
        val ordered: Boolean,
        val maxPacketLifeTime: Int?,
        val maxRetransmits: Int?
    )

    private fun readUInt16Be(buf: ByteArray, off: Int): Int =
        ((buf[off].toInt() and 0xFF) shl 8) or (buf[off + 1].toInt() and 0xFF)

    private fun writeUInt16Be(buf: ByteArray, off: Int, value: Int) {
        buf[off] = ((value ushr 8) and 0xFF).toByte()
        buf[off + 1] = (value and 0xFF).toByte()
    }

    private fun readUInt32Be(buf: ByteArray, off: Int): Long =
        ((buf[off].toLong() and 0xFFL) shl 24) or
            ((buf[off + 1].toLong() and 0xFFL) shl 16) or
            ((buf[off + 2].toLong() and 0xFFL) shl 8) or
            (buf[off + 3].toLong() and 0xFFL)

    private fun writeUInt32Be(buf: ByteArray, off: Int, value: Long) {
        buf[off] = ((value ushr 24) and 0xFFL).toByte()
        buf[off + 1] = ((value ushr 16) and 0xFFL).toByte()
        buf[off + 2] = ((value ushr 8) and 0xFFL).toByte()
        buf[off + 3] = (value and 0xFFL).toByte()
    }

    private fun readUInt32Le(buf: ByteArray, off: Int): Long =
        (buf[off].toLong() and 0xFFL) or
            ((buf[off + 1].toLong() and 0xFFL) shl 8) or
            ((buf[off + 2].toLong() and 0xFFL) shl 16) or
            ((buf[off + 3].toLong() and 0xFFL) shl 24)

    private fun writeUInt32Le(buf: ByteArray, off: Int, value: Long) {
        buf[off] = (value and 0xFFL).toByte()
        buf[off + 1] = ((value ushr 8) and 0xFFL).toByte()
        buf[off + 2] = ((value ushr 16) and 0xFFL).toByte()
        buf[off + 3] = ((value ushr 24) and 0xFFL).toByte()
    }
}
