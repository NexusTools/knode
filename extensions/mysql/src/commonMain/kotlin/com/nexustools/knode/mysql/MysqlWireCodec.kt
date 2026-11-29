package com.nexustools.knode.mysql

import com.nexustools.knode.api.KNodeZlibModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.modules.zlib.KNodeZlib
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * Binary MySQL Client/Server protocol codec supporting `>16 MiB` packet splitting/reassembly,
 * optional `CLIENT_COMPRESS` framing, length-encoded primitives, HandshakeV10/Response41,
 * `ColumnDefinition41`, and both Text and Binary ResultSets / `COM_STMT_EXECUTE`.
 */
object MysqlWireCodec {
    const val MAX_PACKET_PAYLOAD: Int = 0xFFFFFF // 16,777,215 bytes

    data class HandshakeV10(
        val protocolVersion: Int,
        val serverVersion: String,
        val connectionId: Long,
        val authPluginData: ByteArray,
        val capabilityFlags: Int,
        val charsetId: Int,
        val statusFlags: Int,
        val authPluginName: String
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is HandshakeV10) return false
            return protocolVersion == other.protocolVersion &&
                serverVersion == other.serverVersion &&
                connectionId == other.connectionId &&
                authPluginData.contentEquals(other.authPluginData) &&
                capabilityFlags == other.capabilityFlags &&
                charsetId == other.charsetId &&
                statusFlags == other.statusFlags &&
                authPluginName == other.authPluginName
        }

        override fun hashCode(): Int {
            var result = protocolVersion
            result = 31 * result + serverVersion.hashCode()
            result = 31 * result + connectionId.hashCode()
            result = 31 * result + authPluginData.contentHashCode()
            result = 31 * result + capabilityFlags
            result = 31 * result + charsetId
            result = 31 * result + statusFlags
            result = 31 * result + authPluginName.hashCode()
            return result
        }
    }

    data class OkPacket(
        val affectedRows: Long,
        val lastInsertId: Long,
        val statusFlags: Int,
        val warnings: Int,
        val info: String,
        val sessionStateChanges: ByteArray = ByteArray(0)
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is OkPacket) return false
            return affectedRows == other.affectedRows &&
                lastInsertId == other.lastInsertId &&
                statusFlags == other.statusFlags &&
                warnings == other.warnings &&
                info == other.info &&
                sessionStateChanges.contentEquals(other.sessionStateChanges)
        }

        override fun hashCode(): Int {
            var result = affectedRows.hashCode()
            result = 31 * result + lastInsertId.hashCode()
            result = 31 * result + statusFlags
            result = 31 * result + warnings
            result = 31 * result + info.hashCode()
            result = 31 * result + sessionStateChanges.contentHashCode()
            return result
        }
    }

    data class EofPacket(
        val warnings: Int,
        val statusFlags: Int
    )

    data class ErrPacket(
        val errorCode: Int,
        val sqlStateMarker: String,
        val sqlState: String,
        val message: String
    )

    data class AuthSwitchRequest(
        val pluginName: String,
        val pluginData: ByteArray
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is AuthSwitchRequest) return false
            return pluginName == other.pluginName && pluginData.contentEquals(other.pluginData)
        }

        override fun hashCode(): Int = 31 * pluginName.hashCode() + pluginData.contentHashCode()
    }

    data class AuthMoreData(
        val data: ByteArray
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is AuthMoreData) return false
            return data.contentEquals(other.data)
        }

        override fun hashCode(): Int = data.contentHashCode()
    }

    data class StmtPrepareOk(
        val statementId: Int,
        val columnCount: Int,
        val paramCount: Int,
        val warningCount: Int
    )

    /**
     * Stateful framing buffer reassembling arbitrary TCP chunks into complete logical
     * [MysqlWirePacket] messages, including `>16 MiB` multi-packet payloads.
     */
    class FrameAssembler {
        private var buf: ByteArray = ByteArray(8192)
        private var readPos: Int = 0
        private var writePos: Int = 0

        val bufferedBytes: Int get() = writePos - readPos

        fun feed(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
            if (length <= 0) return
            ensureCapacity(length)
            bytes.copyInto(buf, writePos, offset, offset + length)
            writePos += length
        }

        fun drainUnconsumed(): ByteArray {
            val rem = writePos - readPos
            if (rem <= 0) return ByteArray(0)
            val out = buf.copyOfRange(readPos, writePos)
            readPos = 0
            writePos = 0
            return out
        }

        fun nextPacket(): MysqlWirePacket? {
            var scanPos = readPos
            var totalPayloadSize = 0
            var sliceCount = 0
            val sliceStarts = IntArray(8)
            val sliceLengths = IntArray(8)
            var starts = sliceStarts
            var lengths = sliceLengths
            var lastSeq = 0

            while (true) {
                val avail = writePos - scanPos
                if (avail < 4) return null
                val len = (buf[scanPos].toInt() and 0xFF) or
                    ((buf[scanPos + 1].toInt() and 0xFF) shl 8) or
                    ((buf[scanPos + 2].toInt() and 0xFF) shl 16)
                val seq = buf[scanPos + 3].toInt() and 0xFF
                if (avail < 4 + len) return null

                if (sliceCount == starts.size) {
                    starts = starts.copyOf(starts.size * 2)
                    lengths = lengths.copyOf(lengths.size * 2)
                }
                starts[sliceCount] = scanPos + 4
                lengths[sliceCount] = len
                sliceCount++
                totalPayloadSize += len
                lastSeq = seq
                scanPos += 4 + len

                if (len < MAX_PACKET_PAYLOAD) {
                    val combined = if (sliceCount == 1) {
                        buf.copyOfRange(starts[0], starts[0] + lengths[0])
                    } else {
                        val out = ByteArray(totalPayloadSize)
                        var dst = 0
                        for (i in 0 until sliceCount) {
                            val l = lengths[i]
                            if (l > 0) {
                                buf.copyInto(out, dst, starts[i], starts[i] + l)
                                dst += l
                            }
                        }
                        out
                    }
                    readPos = scanPos
                    if (readPos == writePos) {
                        readPos = 0
                        writePos = 0
                    }
                    return MysqlWirePacket(lastSeq, combined)
                }
            }
        }

        private fun ensureCapacity(extra: Int) {
            val rem = writePos - readPos
            if (writePos + extra <= buf.size) return
            if (rem + extra <= buf.size) {
                buf.copyInto(buf, 0, readPos, writePos)
                readPos = 0
                writePos = rem
                return
            }
            val newCap = maxOf(buf.size * 2, rem + extra)
            val next = ByteArray(newCap)
            buf.copyInto(next, 0, readPos, writePos)
            buf = next
            readPos = 0
            writePos = rem
        }
    }

    /**
     * Stateful `CLIENT_COMPRESS` decoder that unwraps 7-byte MySQL compressed frames (via `node:zlib`)
     * and forwards the uncompressed stream into an inner [FrameAssembler].
     */
    class CompressedFrameAssembler {
        private var compBuf: ByteArray = ByteArray(8192)
        private var compReadPos: Int = 0
        private var compWritePos: Int = 0
        private val inner = FrameAssembler()

        private fun zlib(): KNodeZlibModule =
            (KNodeModuleRegistry.getOrNull(KNodeModuleId.ZLIB) as? KNodeZlibModule) ?: KNodeZlib

        fun feed(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
            if (length <= 0) return
            val rem = compWritePos - compReadPos
            if (compWritePos + length > compBuf.size) {
                if (rem + length <= compBuf.size) {
                    compBuf.copyInto(compBuf, 0, compReadPos, compWritePos)
                    compReadPos = 0
                    compWritePos = rem
                } else {
                    val next = ByteArray(maxOf(compBuf.size * 2, rem + length))
                    compBuf.copyInto(next, 0, compReadPos, compWritePos)
                    compBuf = next
                    compReadPos = 0
                    compWritePos = rem
                }
            }
            bytes.copyInto(compBuf, compWritePos, offset, offset + length)
            compWritePos += length

            while (compWritePos - compReadPos >= 7) {
                val compLen = (compBuf[compReadPos].toInt() and 0xFF) or
                    ((compBuf[compReadPos + 1].toInt() and 0xFF) shl 8) or
                    ((compBuf[compReadPos + 2].toInt() and 0xFF) shl 16)
                val uncompLen = (compBuf[compReadPos + 4].toInt() and 0xFF) or
                    ((compBuf[compReadPos + 5].toInt() and 0xFF) shl 8) or
                    ((compBuf[compReadPos + 6].toInt() and 0xFF) shl 16)
                if (compWritePos - compReadPos < 7 + compLen) break
                val rawChunk = compBuf.copyOfRange(compReadPos + 7, compReadPos + 7 + compLen)
                compReadPos += 7 + compLen
                val plain = if (uncompLen == 0) {
                    rawChunk
                } else {
                    zlib().inflateSync(KNodeBuffer.wrap(rawChunk)).toByteArray()
                }
                inner.feed(plain)
            }
            if (compReadPos == compWritePos) {
                compReadPos = 0
                compWritePos = 0
            }
        }

        fun nextPacket(): MysqlWirePacket? = inner.nextPacket()
    }

    /**
     * Splits [payload] into MySQL packets of at most [MAX_PACKET_PAYLOAD] bytes (16 MiB - 1),
     * always terminating with a packet smaller than [MAX_PACKET_PAYLOAD] (including a 0-byte
     * empty packet when [payload.size] is an exact non-zero multiple of [MAX_PACKET_PAYLOAD]).
     * Returns `(framedBytes, nextSequenceId)`.
     */
    fun framePayload(payload: ByteArray, startSequenceId: Int): Pair<ByteArray, Int> {
        if (payload.isEmpty()) {
            val out = byteArrayOf(0, 0, 0, (startSequenceId and 0xFF).toByte())
            return out to ((startSequenceId + 1) and 0xFF)
        }
        val fullChunks = payload.size / MAX_PACKET_PAYLOAD
        val remainder = payload.size % MAX_PACKET_PAYLOAD
        val totalPackets = fullChunks + 1 // always emit trailing < 16 MiB packet (possibly 0 bytes)
        val out = ByteArray(payload.size + totalPackets * 4)

        var srcPos = 0
        var dstPos = 0
        var seq = startSequenceId and 0xFF
        for (i in 0 until totalPackets) {
            val chunkLen = if (i < fullChunks) MAX_PACKET_PAYLOAD else remainder
            out[dstPos++] = (chunkLen and 0xFF).toByte()
            out[dstPos++] = ((chunkLen ushr 8) and 0xFF).toByte()
            out[dstPos++] = ((chunkLen ushr 16) and 0xFF).toByte()
            out[dstPos++] = seq.toByte()
            if (chunkLen > 0) {
                payload.copyInto(out, dstPos, srcPos, srcPos + chunkLen)
                srcPos += chunkLen
                dstPos += chunkLen
            }
            seq = (seq + 1) and 0xFF
        }
        return out to seq
    }

    fun frameCompressedPayload(
        uncompressedPacketBytes: ByteArray,
        compressedSequenceId: Int
    ): Pair<ByteArray, Int> {
        val zlibModule = (KNodeModuleRegistry.getOrNull(KNodeModuleId.ZLIB) as? KNodeZlibModule) ?: KNodeZlib
        val seq = compressedSequenceId and 0xFF
        return if (uncompressedPacketBytes.size < 50) {
            val out = ByteArray(7 + uncompressedPacketBytes.size)
            writeUint24LE(out, 0, uncompressedPacketBytes.size)
            out[3] = seq.toByte()
            writeUint24LE(out, 4, 0)
            uncompressedPacketBytes.copyInto(out, 7)
            out to ((seq + 1) and 0xFF)
        } else {
            val compressed = zlibModule.deflateSync(KNodeBuffer.wrap(uncompressedPacketBytes)).toByteArray()
            if (compressed.size < uncompressedPacketBytes.size) {
                val out = ByteArray(7 + compressed.size)
                writeUint24LE(out, 0, compressed.size)
                out[3] = seq.toByte()
                writeUint24LE(out, 4, uncompressedPacketBytes.size)
                compressed.copyInto(out, 7)
                out to ((seq + 1) and 0xFF)
            } else {
                val out = ByteArray(7 + uncompressedPacketBytes.size)
                writeUint24LE(out, 0, uncompressedPacketBytes.size)
                out[3] = seq.toByte()
                writeUint24LE(out, 4, 0)
                uncompressedPacketBytes.copyInto(out, 7)
                out to ((seq + 1) and 0xFF)
            }
        }
    }

    fun parseHandshakeV10(payload: ByteArray): HandshakeV10 {
        if (payload.isEmpty()) throw MysqlException("Empty MySQL handshake packet")
        var pos = 0
        val protocolVersion = payload[pos++].toInt() and 0xFF
        if (protocolVersion == 0xFF) {
            val err = parseErrPacket(payload, 0)
            throw MysqlException(err.message, err.errorCode, err.sqlState)
        }
        if (protocolVersion != 10) {
            throw MysqlException("Unsupported MySQL protocol version $protocolVersion (expected 10)")
        }
        val (serverVersion, nextPos) = readNullTerminatedString(payload, pos)
        pos = nextPos
        val connectionId = readUInt32LE(payload, pos)
        pos += 4
        val part1 = payload.copyOfRange(pos, pos + 8)
        pos += 8
        pos += 1 // filler 0x00
        val capLow = readUInt16LE(payload, pos)
        pos += 2
        if (pos >= payload.size) {
            return HandshakeV10(protocolVersion, serverVersion, connectionId, part1, capLow, 0, 0, "mysql_native_password")
        }
        val charsetId = payload[pos++].toInt() and 0xFF
        val statusFlags = readUInt16LE(payload, pos)
        pos += 2
        val capHigh = readUInt16LE(payload, pos)
        pos += 2
        val capabilities = capLow or (capHigh shl 16)
        val authDataLen = if ((capabilities and MysqlCapabilities.CLIENT_PLUGIN_AUTH) != 0) {
            payload[pos++].toInt() and 0xFF
        } else {
            pos++
            0
        }
        pos += 10 // reserved zeroes

        var scramble = part1
        var pluginName = ""
        if ((capabilities and MysqlCapabilities.CLIENT_SECURE_CONNECTION) != 0 && pos < payload.size) {
            val part2AllocLen = maxOf(13, authDataLen - 8)
            val avail = minOf(part2AllocLen, payload.size - pos)
            val part2Raw = payload.copyOfRange(pos, pos + avail)
            pos += avail
            // Standard 20-byte scramble + 1 NUL byte => strip the trailing NUL when present
            val part2Trimmed = if (part2Raw.isNotEmpty() && part2Raw.last() == 0.toByte() &&
                (authDataLen == 21 || authDataLen == 0 || 8 + part2Raw.size - 1 == 20)
            ) {
                part2Raw.copyOfRange(0, part2Raw.size - 1)
            } else {
                part2Raw
            }
            scramble = ByteArray(part1.size + part2Trimmed.size)
            part1.copyInto(scramble, 0)
            part2Trimmed.copyInto(scramble, part1.size)
        }
        if ((capabilities and MysqlCapabilities.CLIENT_PLUGIN_AUTH) != 0 && pos < payload.size) {
            val (pname, _) = readNullTerminatedString(payload, pos)
            pluginName = pname
        }
        return HandshakeV10(
            protocolVersion = protocolVersion,
            serverVersion = serverVersion,
            connectionId = connectionId,
            authPluginData = scramble,
            capabilityFlags = capabilities,
            charsetId = charsetId,
            statusFlags = statusFlags,
            authPluginName = pluginName.ifEmpty { "mysql_native_password" }
        )
    }

    fun encodeSslRequest(
        clientCapabilities: Int,
        maxPacketSize: Int = 0x01000000,
        charsetId: Int = MysqlCharset.UTF8MB4_0900_AI_CI.id
    ): ByteArray {
        val out = ByteArray(32)
        val flagsWithSsl = clientCapabilities or MysqlCapabilities.CLIENT_SSL
        writeUInt32LE(out, 0, flagsWithSsl.toLong() and 0xFFFFFFFFL)
        writeUInt32LE(out, 4, maxPacketSize.toLong() and 0xFFFFFFFFL)
        out[8] = (charsetId and 0xFF).toByte()
        return out
    }

    fun encodeHandshakeResponse41(
        options: MysqlConnectOptions,
        clientCapabilities: Int,
        authResponse: ByteArray,
        authPluginName: String,
        maxPacketSize: Int = 0x01000000
    ): ByteArray {
        val out = mutableListOf<Byte>()
        val header = ByteArray(32)
        writeUInt32LE(header, 0, clientCapabilities.toLong() and 0xFFFFFFFFL)
        writeUInt32LE(header, 4, maxPacketSize.toLong() and 0xFFFFFFFFL)
        header[8] = (options.charset.id and 0xFF).toByte()
        for (b in header) out.add(b)

        writeNullTerminatedString(out, options.user)
        if ((clientCapabilities and MysqlCapabilities.CLIENT_PLUGIN_AUTH_LENENC_CLIENT_DATA) != 0) {
            writeLenEncInt(out, authResponse.size.toLong())
            for (b in authResponse) out.add(b)
        } else if ((clientCapabilities and MysqlCapabilities.CLIENT_SECURE_CONNECTION) != 0) {
            out.add(authResponse.size.coerceAtMost(255).toByte())
            for (i in 0 until minOf(authResponse.size, 255)) out.add(authResponse[i])
        } else {
            for (b in authResponse) out.add(b)
            out.add(0)
        }
        val db = options.database
        if ((clientCapabilities and MysqlCapabilities.CLIENT_CONNECT_WITH_DB) != 0 && !db.isNullOrEmpty()) {
            writeNullTerminatedString(out, db)
        }
        if ((clientCapabilities and MysqlCapabilities.CLIENT_PLUGIN_AUTH) != 0) {
            writeNullTerminatedString(out, authPluginName)
        }
        if ((clientCapabilities and MysqlCapabilities.CLIENT_CONNECT_ATTRS) != 0) {
            val attrBytes = mutableListOf<Byte>()
            val allAttrs = linkedMapOf("_client_name" to "knode-mysql", "_client_version" to "1.0.0")
            allAttrs.putAll(options.connectAttributes)
            for ((k, v) in allAttrs) {
                writeLenEncString(attrBytes, k)
                writeLenEncString(attrBytes, v)
            }
            writeLenEncInt(out, attrBytes.size.toLong())
            out.addAll(attrBytes)
        }
        return out.toByteArray()
    }

    fun parseOkPacket(payload: ByteArray, capabilities: Int): OkPacket {
        var pos = 1 // skip 0x00 or 0xFE header
        val (affected, p1) = readLenEncInt(payload, pos)
        val (insertId, p2) = readLenEncInt(payload, p1)
        pos = p2
        var status = 0
        var warnings = 0
        if ((capabilities and MysqlCapabilities.CLIENT_PROTOCOL_41) != 0 && pos + 4 <= payload.size) {
            status = readUInt16LE(payload, pos)
            warnings = readUInt16LE(payload, pos + 2)
            pos += 4
        } else if ((capabilities and MysqlCapabilities.CLIENT_TRANSACTIONS) != 0 && pos + 2 <= payload.size) {
            status = readUInt16LE(payload, pos)
            pos += 2
        }
        var info = ""
        var sessionState = ByteArray(0)
        if ((capabilities and MysqlCapabilities.CLIENT_SESSION_TRACK) != 0) {
            if (pos < payload.size) {
                val (infoStr, p3) = readLenEncString(payload, pos)
                info = infoStr.orEmpty()
                pos = p3
            }
            if ((status and MysqlCapabilities.SERVER_SESSION_STATE_CHANGED) != 0 && pos < payload.size) {
                val (ssBytes, _) = readLenEncBytes(payload, pos)
                sessionState = ssBytes ?: ByteArray(0)
            }
        } else if (pos < payload.size) {
            info = payload.decodeToString(pos, payload.size)
        }
        return OkPacket(affected, insertId, status, warnings, info, sessionState)
    }

    fun parseEofPacket(payload: ByteArray, capabilities: Int): EofPacket {
        if ((capabilities and MysqlCapabilities.CLIENT_PROTOCOL_41) == 0 || payload.size < 5) {
            return EofPacket(0, 0)
        }
        val warnings = readUInt16LE(payload, 1)
        val statusFlags = readUInt16LE(payload, 3)
        return EofPacket(warnings, statusFlags)
    }

    fun parseErrPacket(payload: ByteArray, capabilities: Int): ErrPacket {
        if (payload.size < 3) throw MysqlException("Truncated MySQL ERR packet")
        var pos = 1 // skip 0xFF
        val code = readUInt16LE(payload, pos)
        pos += 2
        var marker = ""
        var sqlState = ""
        if ((capabilities and MysqlCapabilities.CLIENT_PROTOCOL_41) != 0 && pos < payload.size && payload[pos] == '#'.code.toByte()) {
            marker = "#"
            pos++
            if (pos + 5 <= payload.size) {
                sqlState = payload.decodeToString(pos, pos + 5)
                pos += 5
            }
        }
        val msg = if (pos <= payload.size) payload.decodeToString(pos, payload.size) else ""
        return ErrPacket(code, marker, sqlState, msg)
    }

    fun parseAuthSwitchRequest(payload: ByteArray): AuthSwitchRequest {
        val (plugin, nextPos) = readNullTerminatedString(payload, 1)
        val raw = if (nextPos < payload.size) payload.copyOfRange(nextPos, payload.size) else ByteArray(0)
        val data = if (raw.size == 21 && raw.last() == 0.toByte()) raw.copyOfRange(0, 20) else raw
        return AuthSwitchRequest(plugin, data)
    }

    fun parseAuthMoreData(payload: ByteArray): AuthMoreData =
        AuthMoreData(if (payload.size > 1) payload.copyOfRange(1, payload.size) else ByteArray(0))

    fun parseColumnDefinition41(payload: ByteArray): MysqlColumnDefinition {
        var pos = 0
        val (catalog, p1) = readLenEncString(payload, pos); pos = p1
        val (schema, p2) = readLenEncString(payload, pos); pos = p2
        val (table, p3) = readLenEncString(payload, pos); pos = p3
        val (orgTable, p4) = readLenEncString(payload, pos); pos = p4
        val (name, p5) = readLenEncString(payload, pos); pos = p5
        val (orgName, p6) = readLenEncString(payload, pos); pos = p6
        val (_, p7) = readLenEncInt(payload, p6); pos = p7 // fixed length fields marker (0x0C)
        val charset = readUInt16LE(payload, pos); pos += 2
        val columnLen = readUInt32LE(payload, pos); pos += 4
        val typeCode = payload[pos++].toInt() and 0xFF
        val flags = readUInt16LE(payload, pos); pos += 2
        val decimals = payload[pos++].toInt() and 0xFF
        pos += 2 // filler 0x00 0x00
        val defaultVals = if (pos < payload.size) readLenEncBytes(payload, pos).first else null
        return MysqlColumnDefinition(
            catalog = catalog.orEmpty(),
            schema = schema.orEmpty(),
            table = table.orEmpty(),
            orgTable = orgTable.orEmpty(),
            name = name.orEmpty(),
            orgName = orgName.orEmpty(),
            characterSet = charset,
            columnLength = columnLen,
            columnType = MysqlColumnType.fromCode(typeCode),
            flags = flags,
            decimals = decimals,
            defaultValues = defaultVals
        )
    }

    fun parseTextResultSetRow(payload: ByteArray, columns: List<MysqlColumnDefinition>): MysqlRow {
        var pos = 0
        val values = ArrayList<Any?>(columns.size)
        for (col in columns) {
            val (rawBytes, nextPos) = readLenEncBytes(payload, pos)
            pos = nextPos
            if (rawBytes == null) {
                values.add(null)
            } else {
                values.add(decodeTextValue(rawBytes, col))
            }
        }
        return MysqlRow(columns, values)
    }

    fun parseStmtPrepareOk(payload: ByteArray): StmtPrepareOk {
        if (payload.size < 12) throw MysqlException("Truncated COM_STMT_PREPARE_OK packet")
        val stmtId = readInt32LE(payload, 1)
        val colCount = readUInt16LE(payload, 5)
        val paramCount = readUInt16LE(payload, 7)
        val warnings = if (payload.size >= 12) readUInt16LE(payload, 10) else 0
        return StmtPrepareOk(stmtId, colCount, paramCount, warnings)
    }

    fun encodeStmtExecute(
        statementId: Int,
        params: List<Any?>,
        flags: Int = 0,
        iterationCount: Int = 1
    ): ByteArray {
        val out = mutableListOf<Byte>()
        out.add(0x17) // COM_STMT_EXECUTE
        appendInt32LE(out, statementId)
        out.add((flags and 0xFF).toByte())
        appendInt32LE(out, iterationCount)
        if (params.isNotEmpty()) {
            val nullBitmapLen = (params.size + 7) / 8
            val bitmap = ByteArray(nullBitmapLen)
            for (i in params.indices) {
                if (params[i] == null) {
                    bitmap[i / 8] = (bitmap[i / 8].toInt() or (1 shl (i % 8))).toByte()
                }
            }
            for (b in bitmap) out.add(b)
            out.add(1) // new-params-bound-flag

            val types = ArrayList<Pair<MysqlColumnType, Int>>(params.size)
            for (p in params) {
                val spec = when (p) {
                    null -> MysqlColumnType.NULL to 0x00
                    is Boolean -> MysqlColumnType.TINY to 0x00
                    is Byte -> MysqlColumnType.TINY to 0x00
                    is Short -> MysqlColumnType.SHORT to 0x00
                    is Int -> MysqlColumnType.LONG to 0x00
                    is Long -> MysqlColumnType.LONGLONG to 0x00
                    is Float -> MysqlColumnType.FLOAT to 0x00
                    is Double -> MysqlColumnType.DOUBLE to 0x00
                    is ByteArray -> MysqlColumnType.LONG_BLOB to 0x00
                    is KNodeBuffer -> MysqlColumnType.LONG_BLOB to 0x00
                    else -> MysqlColumnType.VAR_STRING to 0x00
                }
                types.add(spec)
                out.add(spec.first.code.toByte())
                out.add(spec.second.toByte())
            }

            for (i in params.indices) {
                val p = params[i] ?: continue
                when (p) {
                    is Boolean -> out.add(if (p) 1 else 0)
                    is Byte -> out.add(p)
                    is Short -> appendInt16LE(out, p.toInt())
                    is Int -> appendInt32LE(out, p)
                    is Long -> appendInt64LE(out, p)
                    is Float -> appendInt32LE(out, p.toRawBits())
                    is Double -> appendInt64LE(out, p.toRawBits())
                    is ByteArray -> writeLenEncBytes(out, p)
                    is KNodeBuffer -> writeLenEncBytes(out, p.toByteArray())
                    else -> writeLenEncString(out, p.toString())
                }
            }
        }
        return out.toByteArray()
    }

    fun parseBinaryResultSetRow(payload: ByteArray, columns: List<MysqlColumnDefinition>): MysqlRow {
        if (payload.isEmpty() || payload[0] != 0x00.toByte()) {
            throw MysqlException("Invalid MySQL binary result row header")
        }
        val bitmapLen = (columns.size + 7 + 2) / 8
        var pos = 1 + bitmapLen
        val values = ArrayList<Any?>(columns.size)
        for (i in columns.indices) {
            val bitPos = i + 2
            val byteIdx = 1 + (bitPos / 8)
            val isNull = ((payload[byteIdx].toInt() and 0xFF) and (1 shl (bitPos % 8))) != 0
            if (isNull) {
                values.add(null)
            } else {
                val (decoded, nextPos) = decodeBinaryValue(payload, pos, columns[i])
                values.add(decoded)
                pos = nextPos
            }
        }
        return MysqlRow(columns, values)
    }

    private fun decodeTextValue(bytes: ByteArray, col: MysqlColumnDefinition): Any {
        return when (col.columnType) {
            MysqlColumnType.TINY,
            MysqlColumnType.SHORT,
            MysqlColumnType.INT24,
            MysqlColumnType.LONG,
            MysqlColumnType.YEAR -> {
                val s = bytes.decodeToString()
                if (col.isUnsigned && (col.columnType == MysqlColumnType.LONG || col.columnType == MysqlColumnType.INT24)) {
                    s.toLongOrNull() ?: s
                } else {
                    s.toIntOrNull() ?: s.toLongOrNull() ?: s
                }
            }
            MysqlColumnType.LONGLONG -> {
                val s = bytes.decodeToString()
                s.toLongOrNull() ?: s
            }
            MysqlColumnType.FLOAT -> {
                val s = bytes.decodeToString()
                s.toFloatOrNull() ?: s
            }
            MysqlColumnType.DOUBLE -> {
                val s = bytes.decodeToString()
                s.toDoubleOrNull() ?: s
            }
            MysqlColumnType.BIT,
            MysqlColumnType.GEOMETRY -> bytes
            MysqlColumnType.BLOB,
            MysqlColumnType.TINY_BLOB,
            MysqlColumnType.MEDIUM_BLOB,
            MysqlColumnType.LONG_BLOB,
            MysqlColumnType.VAR_STRING,
            MysqlColumnType.STRING,
            MysqlColumnType.VARCHAR -> {
                if (col.isBinary) bytes else bytes.decodeToString()
            }
            else -> bytes.decodeToString()
        }
    }

    private fun decodeBinaryValue(
        payload: ByteArray,
        pos: Int,
        col: MysqlColumnDefinition
    ): Pair<Any?, Int> {
        return when (col.columnType) {
            MysqlColumnType.NULL -> null to pos
            MysqlColumnType.TINY -> {
                val b = payload[pos]
                val v = if (col.isUnsigned) b.toInt() and 0xFF else b.toInt()
                v to (pos + 1)
            }
            MysqlColumnType.SHORT,
            MysqlColumnType.YEAR -> {
                val v = if (col.isUnsigned) readUInt16LE(payload, pos) else readInt16LE(payload, pos)
                v to (pos + 2)
            }
            MysqlColumnType.INT24,
            MysqlColumnType.LONG -> {
                val v: Number = if (col.isUnsigned) readUInt32LE(payload, pos) else readInt32LE(payload, pos)
                v to (pos + 4)
            }
            MysqlColumnType.LONGLONG -> {
                val v = readInt64LE(payload, pos)
                v to (pos + 8)
            }
            MysqlColumnType.FLOAT -> {
                val bits = readInt32LE(payload, pos)
                Float.fromBits(bits) to (pos + 4)
            }
            MysqlColumnType.DOUBLE -> {
                val bits = readInt64LE(payload, pos)
                Double.fromBits(bits) to (pos + 8)
            }
            MysqlColumnType.DATE,
            MysqlColumnType.NEWDATE -> decodeBinaryDate(payload, pos)
            MysqlColumnType.DATETIME,
            MysqlColumnType.DATETIME2,
            MysqlColumnType.TIMESTAMP,
            MysqlColumnType.TIMESTAMP2 -> decodeBinaryDateTime(payload, pos)
            MysqlColumnType.TIME,
            MysqlColumnType.TIME2 -> decodeBinaryTime(payload, pos)
            MysqlColumnType.BIT,
            MysqlColumnType.GEOMETRY -> {
                val (bytes, nextPos) = readLenEncBytes(payload, pos)
                (bytes ?: ByteArray(0)) to nextPos
            }
            MysqlColumnType.BLOB,
            MysqlColumnType.TINY_BLOB,
            MysqlColumnType.MEDIUM_BLOB,
            MysqlColumnType.LONG_BLOB,
            MysqlColumnType.VAR_STRING,
            MysqlColumnType.STRING,
            MysqlColumnType.VARCHAR -> {
                val (bytes, nextPos) = readLenEncBytes(payload, pos)
                val b = bytes ?: ByteArray(0)
                val value: Any = if (col.isBinary) b else b.decodeToString()
                value to nextPos
            }
            else -> {
                val (str, nextPos) = readLenEncString(payload, pos)
                str.orEmpty() to nextPos
            }
        }
    }

    private fun decodeBinaryDate(payload: ByteArray, pos: Int): Pair<String, Int> {
        val len = payload[pos].toInt() and 0xFF
        if (len == 0) return "0000-00-00" to (pos + 1)
        val year = readUInt16LE(payload, pos + 1)
        val month = payload[pos + 3].toInt() and 0xFF
        val day = payload[pos + 4].toInt() and 0xFF
        return "${pad4(year)}-${pad2(month)}-${pad2(day)}" to (pos + 1 + len)
    }

    private fun decodeBinaryDateTime(payload: ByteArray, pos: Int): Pair<String, Int> {
        val len = payload[pos].toInt() and 0xFF
        if (len == 0) return "0000-00-00 00:00:00" to (pos + 1)
        val year = readUInt16LE(payload, pos + 1)
        val month = payload[pos + 3].toInt() and 0xFF
        val day = payload[pos + 4].toInt() and 0xFF
        val base = "${pad4(year)}-${pad2(month)}-${pad2(day)}"
        if (len <= 4) return "$base 00:00:00" to (pos + 1 + len)
        val hour = payload[pos + 5].toInt() and 0xFF
        val min = payload[pos + 6].toInt() and 0xFF
        val sec = payload[pos + 7].toInt() and 0xFF
        val dt = "$base ${pad2(hour)}:${pad2(min)}:${pad2(sec)}"
        return if (len >= 11) {
            val micro = readUInt32LE(payload, pos + 8)
            "$dt.${micro.toString().padStart(6, '0')}" to (pos + 1 + len)
        } else {
            dt to (pos + 1 + len)
        }
    }

    private fun decodeBinaryTime(payload: ByteArray, pos: Int): Pair<String, Int> {
        val len = payload[pos].toInt() and 0xFF
        if (len == 0) return "00:00:00" to (pos + 1)
        val isNeg = (payload[pos + 1].toInt() and 0xFF) != 0
        val days = readUInt32LE(payload, pos + 2)
        val hour = payload[pos + 6].toInt() and 0xFF
        val min = payload[pos + 7].toInt() and 0xFF
        val sec = payload[pos + 8].toInt() and 0xFF
        val totalHours = days * 24L + hour
        val sign = if (isNeg) "-" else ""
        val base = "$sign${totalHours.toString().padStart(2, '0')}:${pad2(min)}:${pad2(sec)}"
        return if (len >= 12) {
            val micro = readUInt32LE(payload, pos + 9)
            "$base.${micro.toString().padStart(6, '0')}" to (pos + 1 + len)
        } else {
            base to (pos + 1 + len)
        }
    }

    fun readLenEncInt(buf: ByteArray, pos: Int): Pair<Long, Int> {
        val (value, nextPos) = readLenEncIntOrNull(buf, pos)
        return (value ?: 0L) to nextPos
    }

    fun readLenEncIntOrNull(buf: ByteArray, pos: Int): Pair<Long?, Int> {
        if (pos >= buf.size) throw MysqlException("Unexpected end of buffer reading lenenc int")
        val first = buf[pos].toInt() and 0xFF
        return when {
            first < 0xFB -> first.toLong() to (pos + 1)
            first == 0xFB -> null to (pos + 1)
            first == 0xFC -> readUInt16LE(buf, pos + 1).toLong() to (pos + 3)
            first == 0xFD -> readUInt24LE(buf, pos + 1).toLong() to (pos + 4)
            else -> readInt64LE(buf, pos + 1) to (pos + 9)
        }
    }

    fun writeLenEncInt(out: MutableList<Byte>, value: Long) {
        when {
            value in 0..250 -> out.add(value.toByte())
            value in 251..65535 -> {
                out.add(0xFC.toByte())
                out.add((value and 0xFF).toByte())
                out.add(((value ushr 8) and 0xFF).toByte())
            }
            value in 65536..16777215 -> {
                out.add(0xFD.toByte())
                out.add((value and 0xFF).toByte())
                out.add(((value ushr 8) and 0xFF).toByte())
                out.add(((value ushr 16) and 0xFF).toByte())
            }
            else -> {
                out.add(0xFE.toByte())
                appendInt64LE(out, value)
            }
        }
    }

    fun readLenEncBytes(buf: ByteArray, pos: Int): Pair<ByteArray?, Int> {
        val (len, dataStart) = readLenEncIntOrNull(buf, pos)
        if (len == null) return null to dataStart
        val count = len.toInt()
        if (dataStart + count > buf.size) {
            throw MysqlException("Truncated lenenc byte string: need $count at $dataStart of ${buf.size}")
        }
        return buf.copyOfRange(dataStart, dataStart + count) to (dataStart + count)
    }

    fun readLenEncString(buf: ByteArray, pos: Int): Pair<String?, Int> {
        val (bytes, nextPos) = readLenEncBytes(buf, pos)
        return bytes?.decodeToString() to nextPos
    }

    fun writeLenEncBytes(out: MutableList<Byte>, bytes: ByteArray) {
        writeLenEncInt(out, bytes.size.toLong())
        for (b in bytes) out.add(b)
    }

    fun writeLenEncString(out: MutableList<Byte>, text: String) {
        writeLenEncBytes(out, text.encodeToByteArray())
    }

    fun readNullTerminatedString(buf: ByteArray, pos: Int): Pair<String, Int> {
        var end = pos
        while (end < buf.size && buf[end] != 0.toByte()) end++
        val str = buf.decodeToString(pos, end)
        val next = if (end < buf.size) end + 1 else end
        return str to next
    }

    fun writeNullTerminatedString(out: MutableList<Byte>, text: String) {
        for (b in text.encodeToByteArray()) out.add(b)
        out.add(0)
    }

    fun readUInt16LE(buf: ByteArray, pos: Int): Int =
        (buf[pos].toInt() and 0xFF) or ((buf[pos + 1].toInt() and 0xFF) shl 8)

    fun readInt16LE(buf: ByteArray, pos: Int): Int = readUInt16LE(buf, pos).toShort().toInt()

    fun readUInt24LE(buf: ByteArray, pos: Int): Int =
        (buf[pos].toInt() and 0xFF) or
            ((buf[pos + 1].toInt() and 0xFF) shl 8) or
            ((buf[pos + 2].toInt() and 0xFF) shl 16)

    fun readUInt32LE(buf: ByteArray, pos: Int): Long =
        (buf[pos].toLong() and 0xFFL) or
            ((buf[pos + 1].toLong() and 0xFFL) shl 8) or
            ((buf[pos + 2].toLong() and 0xFFL) shl 16) or
            ((buf[pos + 3].toLong() and 0xFFL) shl 24)

    fun readInt32LE(buf: ByteArray, pos: Int): Int = readUInt32LE(buf, pos).toInt()

    fun readInt64LE(buf: ByteArray, pos: Int): Long =
        (buf[pos].toLong() and 0xFFL) or
            ((buf[pos + 1].toLong() and 0xFFL) shl 8) or
            ((buf[pos + 2].toLong() and 0xFFL) shl 16) or
            ((buf[pos + 3].toLong() and 0xFFL) shl 24) or
            ((buf[pos + 4].toLong() and 0xFFL) shl 32) or
            ((buf[pos + 5].toLong() and 0xFFL) shl 40) or
            ((buf[pos + 6].toLong() and 0xFFL) shl 48) or
            ((buf[pos + 7].toLong() and 0xFFL) shl 56)

    fun writeUint24LE(buf: ByteArray, pos: Int, value: Int) {
        buf[pos] = (value and 0xFF).toByte()
        buf[pos + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[pos + 2] = ((value ushr 16) and 0xFF).toByte()
    }

    fun writeUInt32LE(buf: ByteArray, pos: Int, value: Long) {
        buf[pos] = (value and 0xFFL).toByte()
        buf[pos + 1] = ((value ushr 8) and 0xFFL).toByte()
        buf[pos + 2] = ((value ushr 16) and 0xFFL).toByte()
        buf[pos + 3] = ((value ushr 24) and 0xFFL).toByte()
    }

    fun appendInt16LE(out: MutableList<Byte>, value: Int) {
        out.add((value and 0xFF).toByte())
        out.add(((value ushr 8) and 0xFF).toByte())
    }

    fun appendInt32LE(out: MutableList<Byte>, value: Int) {
        out.add((value and 0xFF).toByte())
        out.add(((value ushr 8) and 0xFF).toByte())
        out.add(((value ushr 16) and 0xFF).toByte())
        out.add(((value ushr 24) and 0xFF).toByte())
    }

    fun appendInt64LE(out: MutableList<Byte>, value: Long) {
        for (shift in 0..56 step 8) {
            out.add(((value ushr shift) and 0xFFL).toByte())
        }
    }

    private fun pad2(v: Int): String = v.toString().padStart(2, '0')
    private fun pad4(v: Int): String = v.toString().padStart(4, '0')
}
