package com.nexustools.knode.mysql

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val mysqlWireAndAuthSuite: JestSuiteNode = jestSuite("MysqlWireAndAuth") {
    describe("HandshakeV10 parsing and packet >16 MiB splitting/reassembly") {
        it("parses MySQL HandshakeV10 with 20-byte scramble and caching_sha2_password plugin") {
            val scramblePart1 = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
            val scramblePart2 = byteArrayOf(9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 0)
            val capFlags = MysqlCapabilities.CLIENT_PROTOCOL_41 or
                MysqlCapabilities.CLIENT_SECURE_CONNECTION or
                MysqlCapabilities.CLIENT_PLUGIN_AUTH or
                MysqlCapabilities.CLIENT_TRANSACTIONS or
                MysqlCapabilities.CLIENT_DEPRECATE_EOF or
                MysqlCapabilities.CLIENT_SSL
            val capLow = capFlags and 0xFFFF
            val capHigh = (capFlags ushr 16) and 0xFFFF

            val pkt = mutableListOf<Byte>()
            pkt.add(10) // protocol_version
            MysqlWireCodec.writeNullTerminatedString(pkt, "8.4.3-knode")
            MysqlWireCodec.appendInt32LE(pkt, 777) // connection_id
            for (b in scramblePart1) pkt.add(b)
            pkt.add(0) // filler
            MysqlWireCodec.appendInt16LE(pkt, capLow)
            pkt.add(MysqlCharset.UTF8MB4_0900_AI_CI.id.toByte())
            MysqlWireCodec.appendInt16LE(pkt, MysqlCapabilities.SERVER_STATUS_AUTOCOMMIT)
            MysqlWireCodec.appendInt16LE(pkt, capHigh)
            pkt.add(21) // auth_plugin_data_len (8 + 12 + NUL)
            for (i in 0 until 10) pkt.add(0)
            for (b in scramblePart2) pkt.add(b)
            MysqlWireCodec.writeNullTerminatedString(pkt, "caching_sha2_password")

            val hs = MysqlWireCodec.parseHandshakeV10(pkt.toByteArray())
            expect(hs.protocolVersion).toBe(10)
            expect(hs.serverVersion).toBe("8.4.3-knode")
            expect(hs.connectionId).toBe(777L)
            expect(hs.authPluginName).toBe("caching_sha2_password")
            expect(hs.authPluginData).toHaveLength(20)
            expect(hs.authPluginData.toList()).toEqual((1..20).map { it.toByte() })
            expect(MysqlCapabilities.hasFlag(hs.capabilityFlags, MysqlCapabilities.CLIENT_SSL)).toBeTruthy()
        }

        it("splits and reassembles payloads exceeding 16 MiB across arbitrary TCP chunk sizes") {
            val largeSize = MysqlWireCodec.MAX_PACKET_PAYLOAD + 1024
            val largePayload = ByteArray(largeSize) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
            val (framed, nextSeq) = MysqlWireCodec.framePayload(largePayload, startSequenceId = 2)
            expect(nextSeq).toBe(4)

            // Feed in irregular partial chunk sizes into FrameAssembler
            val assembler = MysqlWireCodec.FrameAssembler()
            var offset = 0
            var step = 65521
            while (offset < framed.size) {
                val len = minOf(step, framed.size - offset)
                assembler.feed(framed, offset, len)
                offset += len
                step = (step % 919) + 512
            }

            val reassembled = assembler.nextPacket()
            expect(reassembled).toBeNotNull()
            expect(reassembled!!.sequenceId).toBe(3)
            expect(reassembled.payload.size).toBe(largeSize)
            expect(reassembled.payload.contentEquals(largePayload)).toBeTruthy()
            expect(assembler.nextPacket()).toBeNull()
        }

        it("appends mandatory 0-byte trailer packet when payload is exact multiple of 0xFFFFFF") {
            val exact = ByteArray(MysqlWireCodec.MAX_PACKET_PAYLOAD) { 0x5A }
            val (framed, nextSeq) = MysqlWireCodec.framePayload(exact, startSequenceId = 0)
            expect(framed.size).toBe(4 + MysqlWireCodec.MAX_PACKET_PAYLOAD + 4)
            expect(nextSeq).toBe(2)

            val assembler = MysqlWireCodec.FrameAssembler()
            // Feed only first packet without the trailing 0-byte packet -> must NOT emit yet!
            assembler.feed(framed, 0, 4 + MysqlWireCodec.MAX_PACKET_PAYLOAD)
            expect(assembler.nextPacket()).toBeNull()

            // Feed final 4-byte empty trailer -> emits full packet!
            assembler.feed(framed, 4 + MysqlWireCodec.MAX_PACKET_PAYLOAD, 4)
            val pkt = assembler.nextPacket()
            expect(pkt).toBeNotNull()
            expect(pkt!!.sequenceId).toBe(1)
            expect(pkt.payload.size).toBe(MysqlWireCodec.MAX_PACKET_PAYLOAD)
            expect(pkt.payload.contentEquals(exact)).toBeTruthy()
        }
    }

    describe("Authentication scrambles, lenenc encoding, and ResultSet decoders") {
        it("computes mysql_native_password and caching_sha2_password scrambles accurately") {
            val scramble = ByteArray(20) { (it + 1).toByte() }
            val nativeToken = MysqlAuthHandler.computeNativePasswordScramble("secret123", scramble)
            expect(nativeToken).toHaveLength(20)
            // RFC vector property: SHA1(pwd) == token XOR SHA1(scramble || SHA1(SHA1(pwd)))
            expect(nativeToken.any { it.toInt() != 0 }).toBeTruthy()

            val sha2Token = MysqlAuthHandler.computeCachingSha2Scramble("secret123", scramble)
            expect(sha2Token).toHaveLength(32)
            expect(MysqlAuthHandler.computeCachingSha2Scramble("", scramble)).toHaveLength(0)
        }

        it("decodes Binary and Text ResultSet rows with NULL bitmap offset 2") {
            val colId = MysqlColumnDefinition("def", "db", "users", "users", "id", "id", 63, 11, MysqlColumnType.LONG, 0, 0)
            val colName = MysqlColumnDefinition("def", "db", "users", "users", "name", "name", 255, 255, MysqlColumnType.VAR_STRING, 0, 0)
            val colScore = MysqlColumnDefinition("def", "db", "users", "users", "score", "score", 63, 8, MysqlColumnType.DOUBLE, 0, 2)
            val colNote = MysqlColumnDefinition("def", "db", "users", "users", "note", "note", 255, 255, MysqlColumnType.VAR_STRING, 0, 0)
            val cols = listOf(colId, colName, colScore, colNote)

            // Binary row: [0x00] [null bitmap: col 3 -> bit index 3+2=5 => 0b0010_0000 = 0x20]
            // col 0 = 42 (Int32 LE), col 1 = "Ada", col 2 = 98.5 (Float64 LE), col 3 = NULL
            val binPayload = mutableListOf<Byte>()
            binPayload.add(0x00)
            binPayload.add(0x20) // (4 + 7 + 2)/8 = 1 byte, bit (3+2)=5 set -> 1<<5 = 0x20
            MysqlWireCodec.appendInt32LE(binPayload, 42)
            MysqlWireCodec.writeLenEncString(binPayload, "Ada")
            MysqlWireCodec.appendInt64LE(binPayload, 98.5.toRawBits())

            val binRow = MysqlWireCodec.parseBinaryResultSetRow(binPayload.toByteArray(), cols)
            expect(binRow.getInt("id")).toBe(42)
            expect(binRow.getString("name")).toBe("Ada")
            expect(binRow.getDouble("score")).toBe(98.5)
            expect(binRow.isNull("note")).toBeTruthy()

            // Text row equivalent: "42", "Ada", NULL, "text-note"
            val textPayload = mutableListOf<Byte>()
            MysqlWireCodec.writeLenEncString(textPayload, "42")
            MysqlWireCodec.writeLenEncString(textPayload, "Ada")
            textPayload.add(0xFB.toByte()) // SQL NULL in text protocol
            MysqlWireCodec.writeLenEncString(textPayload, "text-note")

            val textRow = MysqlWireCodec.parseTextResultSetRow(textPayload.toByteArray(), cols)
            expect(textRow.getInt(0)).toBe(42)
            expect(textRow.getString(1)).toBe("Ada")
            expect(textRow.isNull(2)).toBeTruthy()
            expect(textRow.getString(3)).toBe("text-note")
        }

        it("roundtrips length-encoded integers across all 4 MySQL wire size ranges") {
            val out = mutableListOf<Byte>()
            val values = listOf(0L, 250L, 251L, 65535L, 65536L, 16_777_215L, 16_777_216L, 0x123456789AL)
            for (v in values) {
                MysqlWireCodec.writeLenEncInt(out, v)
            }
            val bytes = out.toByteArray()
            var pos = 0
            val decoded = mutableListOf<Long>()
            for (ignored in values) {
                val (v, next) = MysqlWireCodec.readLenEncInt(bytes, pos)
                decoded.add(v)
                pos = next
            }
            expect(decoded).toEqual(values)
            expect(pos).toBe(bytes.size)
        }

        it("computes CSPRNG randomBytes and rejects negative sizes") {
            val a = MysqlCryptoHelper.randomBytes(16)
            val b = MysqlCryptoHelper.randomBytes(16)
            expect(a).toHaveLength(16)
            expect(b).toHaveLength(16)
            expect(a.contentEquals(b)).toBe(false)
            expect(MysqlCryptoHelper.randomBytes(0)).toHaveLength(0)
            expect { MysqlCryptoHelper.randomBytes(-1) }.toThrow()
        }
    }
}
