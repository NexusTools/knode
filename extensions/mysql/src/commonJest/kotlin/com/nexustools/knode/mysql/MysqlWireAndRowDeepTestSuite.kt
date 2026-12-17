package com.nexustools.knode.mysql

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.toList

@JestSuite
val mysqlWireAndRowDeepSuite: JestSuiteNode = jestSuite("MysqlWireAndRowDeep") {
    beforeEach {
        ensureMysqlTestRuntime()
    }
    describe("MysqlWireCodec packet codecs, column types, compression, and error paths") {
        it("parses HandshakeV10 errors, truncated headers, SSLRequest, and HandshakeResponse41 variants") {
            expect { MysqlWireCodec.parseHandshakeV10(ByteArray(0)) }.toThrow(MysqlException::class)
            expect { MysqlWireCodec.parseHandshakeV10(byteArrayOf(9, 0)) }.toThrow(MysqlException::class)

            // Handshake ERR packet (0xFF)
            val hsErr = mutableListOf<Byte>(0xFF.toByte())
            MysqlWireCodec.appendInt16LE(hsErr, 1040)
            hsErr.add('#'.code.toByte())
            hsErr.addAll("08004".encodeToByteArray().toList())
            hsErr.addAll("Too many connections".encodeToByteArray().toList())
            expect { MysqlWireCodec.parseHandshakeV10(hsErr.toByteArray()) }.toThrow("Too many connections")

            // Minimal HandshakeV10 ending after capLow
            val minimal = mutableListOf<Byte>(10)
            MysqlWireCodec.writeNullTerminatedString(minimal, "5.5.0")
            MysqlWireCodec.appendInt32LE(minimal, 11)
            minimal.addAll(ByteArray(8) { 1 }.toList())
            minimal.add(0)
            MysqlWireCodec.appendInt16LE(minimal, MysqlCapabilities.CLIENT_PROTOCOL_41)
            val parsedMin = MysqlWireCodec.parseHandshakeV10(minimal.toByteArray())
            expect(parsedMin.serverVersion).toBe("5.5.0")
            expect(parsedMin.authPluginName).toBe("mysql_native_password")

            expect(
                MysqlWireCodec.parseHandshakeV10(minimal.toByteArray()) ==
                    MysqlWireCodec.parseHandshakeV10(minimal.toByteArray())
            ).toBe(true)
            expect(parsedMin.hashCode()).toBe(MysqlWireCodec.parseHandshakeV10(minimal.toByteArray()).hashCode())

            val sslReq = MysqlWireCodec.encodeSslRequest(MysqlCapabilities.CLIENT_PROTOCOL_41)
            expect(sslReq).toHaveLength(32)
            expect(
                MysqlCapabilities.hasFlag(
                    MysqlWireCodec.readInt32LE(sslReq, 0),
                    MysqlCapabilities.CLIENT_SSL
                )
            ).toBeTruthy()

            val opts = MysqlConnectOptions(
                user = "alice",
                database = "mydb",
                connectAttributes = mapOf("app" to "test")
            )
            val respLenenc = MysqlWireCodec.encodeHandshakeResponse41(
                opts,
                MysqlCapabilities.CLIENT_PROTOCOL_41 or
                    MysqlCapabilities.CLIENT_PLUGIN_AUTH_LENENC_CLIENT_DATA or
                    MysqlCapabilities.CLIENT_CONNECT_WITH_DB or
                    MysqlCapabilities.CLIENT_PLUGIN_AUTH or
                    MysqlCapabilities.CLIENT_CONNECT_ATTRS,
                byteArrayOf(1, 2, 3),
                "caching_sha2_password"
            )
            expect(respLenenc.size).toBeGreaterThan(40)

            val respSecure = MysqlWireCodec.encodeHandshakeResponse41(
                opts,
                MysqlCapabilities.CLIENT_PROTOCOL_41 or MysqlCapabilities.CLIENT_SECURE_CONNECTION,
                byteArrayOf(4, 5),
                "mysql_native_password"
            )
            expect(respSecure.size).toBeGreaterThan(35)

            val respLegacy = MysqlWireCodec.encodeHandshakeResponse41(
                opts,
                MysqlCapabilities.CLIENT_PROTOCOL_41,
                byteArrayOf(6, 7),
                "mysql_native_password"
            )
            expect(respLegacy.size).toBeGreaterThan(35)
        }

        it("parses OK, EOF, ERR, AuthSwitch, AuthMoreData, ColumnDefinition41, and StmtPrepareOk packets") {
            // OK with session tracking
            val okBytes = mutableListOf<Byte>(0x00)
            MysqlWireCodec.writeLenEncInt(okBytes, 3L)
            MysqlWireCodec.writeLenEncInt(okBytes, 99L)
            MysqlWireCodec.appendInt16LE(
                okBytes,
                MysqlCapabilities.SERVER_STATUS_AUTOCOMMIT or MysqlCapabilities.SERVER_SESSION_STATE_CHANGED
            )
            MysqlWireCodec.appendInt16LE(okBytes, 1)
            MysqlWireCodec.writeLenEncString(okBytes, "Records: 3")
            MysqlWireCodec.writeLenEncBytes(okBytes, byteArrayOf(0x01, 0x02))
            val ok = MysqlWireCodec.parseOkPacket(
                okBytes.toByteArray(),
                MysqlCapabilities.CLIENT_PROTOCOL_41 or MysqlCapabilities.CLIENT_SESSION_TRACK
            )
            expect(ok.affectedRows).toBe(3L)
            expect(ok.lastInsertId).toBe(99L)
            expect(ok.warnings).toBe(1)
            expect(ok.info).toBe("Records: 3")
            expect(ok.sessionStateChanges).toEqual(byteArrayOf(0x01, 0x02))
            expect(ok == ok.copy()).toBe(true)
            expect(ok.hashCode()).toBe(ok.copy().hashCode())

            // OK with CLIENT_TRANSACTIONS only + trailing info
            val txOkBytes = mutableListOf<Byte>(0x00, 1, 2)
            MysqlWireCodec.appendInt16LE(txOkBytes, 2)
            txOkBytes.addAll("ok-info".encodeToByteArray().toList())
            val txOk = MysqlWireCodec.parseOkPacket(txOkBytes.toByteArray(), MysqlCapabilities.CLIENT_TRANSACTIONS)
            expect(txOk.statusFlags).toBe(2)
            expect(txOk.info).toBe("ok-info")

            // EOF pre-4.1 vs 4.1
            expect(MysqlWireCodec.parseEofPacket(byteArrayOf(0xFE.toByte()), 0)).toEqual(MysqlWireCodec.EofPacket(0, 0))
            val eof41 = byteArrayOf(0xFE.toByte(), 2, 0, 8, 0)
            expect(MysqlWireCodec.parseEofPacket(eof41, MysqlCapabilities.CLIENT_PROTOCOL_41))
                .toEqual(MysqlWireCodec.EofPacket(2, 8))

            // ERR packet & truncated ERR
            expect { MysqlWireCodec.parseErrPacket(byteArrayOf(0xFF.toByte(), 1), 0) }.toThrow(MysqlException::class)
            val errRaw = mutableListOf<Byte>(0xFF.toByte())
            MysqlWireCodec.appendInt16LE(errRaw, 1062)
            errRaw.add('#'.code.toByte())
            errRaw.addAll("23000".encodeToByteArray().toList())
            errRaw.addAll("Duplicate entry".encodeToByteArray().toList())
            val parsedErr = MysqlWireCodec.parseErrPacket(errRaw.toByteArray(), MysqlCapabilities.CLIENT_PROTOCOL_41)
            expect(parsedErr.errorCode).toBe(1062)
            expect(parsedErr.sqlState).toBe("23000")
            expect(parsedErr.message).toBe("Duplicate entry")

            // AuthSwitchRequest (21-byte scramble with trailing NUL) & AuthMoreData
            val sw = mutableListOf<Byte>(0xFE.toByte())
            MysqlWireCodec.writeNullTerminatedString(sw, "mysql_native_password")
            sw.addAll(ByteArray(20) { (it + 1).toByte() }.toList())
            sw.add(0)
            val parsedSw = MysqlWireCodec.parseAuthSwitchRequest(sw.toByteArray())
            expect(parsedSw.pluginName).toBe("mysql_native_password")
            expect(parsedSw.pluginData).toHaveLength(20)
            expect(MysqlWireCodec.parseAuthMoreData(byteArrayOf(0x01, 0x04)).data).toEqual(byteArrayOf(0x04))

            // ColumnDefinition41 with defaultValues
            val colOut = mutableListOf<Byte>()
            MysqlWireCodec.writeLenEncString(colOut, "def")
            MysqlWireCodec.writeLenEncString(colOut, "db")
            MysqlWireCodec.writeLenEncString(colOut, "tbl")
            MysqlWireCodec.writeLenEncString(colOut, "tbl")
            MysqlWireCodec.writeLenEncString(colOut, "amount")
            MysqlWireCodec.writeLenEncString(colOut, "amount")
            MysqlWireCodec.writeLenEncInt(colOut, 0x0C)
            MysqlWireCodec.appendInt16LE(colOut, MysqlCharset.BINARY.id)
            MysqlWireCodec.appendInt32LE(colOut, 16)
            colOut.add(MysqlColumnType.LONG.code.toByte())
            MysqlWireCodec.appendInt16LE(
                colOut,
                MysqlColumnDefinition.NOT_NULL_FLAG or
                    MysqlColumnDefinition.PRI_KEY_FLAG or
                    MysqlColumnDefinition.UNSIGNED_FLAG or
                    MysqlColumnDefinition.AUTO_INCREMENT_FLAG
            )
            colOut.add(0)
            MysqlWireCodec.appendInt16LE(colOut, 0)
            MysqlWireCodec.writeLenEncString(colOut, "0")
            val colDef = MysqlWireCodec.parseColumnDefinition41(colOut.toByteArray())
            expect(colDef.name).toBe("amount")
            expect(colDef.isNotNull).toBe(true)
            expect(colDef.isPrimaryKey).toBe(true)
            expect(colDef.isUnsigned).toBe(true)
            expect(colDef.isBinary).toBe(true)
            expect(colDef.isAutoIncrement).toBe(true)
            expect(colDef.defaultValues?.decodeToString()).toBe("0")
            expect(colDef == colDef.copy()).toBe(true)
            expect(colDef.hashCode()).toBe(colDef.copy().hashCode())

            // StmtPrepareOk valid & truncated
            expect { MysqlWireCodec.parseStmtPrepareOk(byteArrayOf(0, 1, 2)) }.toThrow(MysqlException::class)
            val prepBytes = ByteArray(12)
            MysqlWireCodec.writeUInt32LE(prepBytes, 1, 42)
            prepBytes[5] = 3; prepBytes[7] = 2; prepBytes[10] = 1
            val prepOk = MysqlWireCodec.parseStmtPrepareOk(prepBytes)
            expect(prepOk).toEqual(MysqlWireCodec.StmtPrepareOk(42, 3, 2, 1))
        }

        it("decodes Binary and Text ResultSet rows across all MySQL column types and >8-column NULL bitmaps") {
            fun col(name: String, type: MysqlColumnType, flags: Int = 0, charset: Int = 63): MysqlColumnDefinition =
                MysqlColumnDefinition("def", "db", "t", "t", name, name, charset, 64, type, flags, 0)

            val cols = listOf(
                col("c_tiny", MysqlColumnType.TINY),
                col("c_utiny", MysqlColumnType.TINY, MysqlColumnDefinition.UNSIGNED_FLAG),
                col("c_short", MysqlColumnType.SHORT),
                col("c_ushort", MysqlColumnType.SHORT, MysqlColumnDefinition.UNSIGNED_FLAG),
                col("c_long", MysqlColumnType.LONG),
                col("c_ulong", MysqlColumnType.LONG, MysqlColumnDefinition.UNSIGNED_FLAG),
                col("c_ll", MysqlColumnType.LONGLONG),
                col("c_flt", MysqlColumnType.FLOAT),
                col("c_dbl", MysqlColumnType.DOUBLE),
                col("c_dec", MysqlColumnType.NEWDECIMAL),
                col("c_date", MysqlColumnType.DATE),
                col("c_dt", MysqlColumnType.DATETIME2),
                col("c_time", MysqlColumnType.TIME2),
                col("c_bit", MysqlColumnType.BIT, MysqlColumnDefinition.BINARY_FLAG),
                col("c_blob", MysqlColumnType.BLOB, MysqlColumnDefinition.BINARY_FLAG),
                col("c_null", MysqlColumnType.VAR_STRING)
            )

            // 16 columns -> bitmapLen = (16 + 7 + 2) / 8 = 3 bytes. Col 15 null -> bit 15+2 = 17 -> byte 2, bit 1 (0x02)
            val bin = mutableListOf<Byte>(0x00)
            bin.add(0x00); bin.add(0x00); bin.add(0x02)
            bin.add((-5).toByte()) // c_tiny
            bin.add(250.toByte()) // c_utiny
            MysqlWireCodec.appendInt16LE(bin, -300) // c_short
            MysqlWireCodec.appendInt16LE(bin, 65000) // c_ushort
            MysqlWireCodec.appendInt32LE(bin, -100000) // c_long
            MysqlWireCodec.appendInt32LE(bin, 0x90000000.toInt()) // c_ulong -> 2415919104L
            MysqlWireCodec.appendInt64LE(bin, 9_000_000_000_000L) // c_ll
            MysqlWireCodec.appendInt32LE(bin, 1.5f.toRawBits()) // c_flt
            MysqlWireCodec.appendInt64LE(bin, 2.25.toRawBits()) // c_dbl
            MysqlWireCodec.writeLenEncString(bin, "123.45") // c_dec
            // DATE: len=4, year=2025, month=11, day=30
            bin.add(4); MysqlWireCodec.appendInt16LE(bin, 2025); bin.add(11); bin.add(30)
            // DATETIME2: len=11, 2025-11-30 14:05:09.000123
            bin.add(11); MysqlWireCodec.appendInt16LE(bin, 2025); bin.add(11); bin.add(30)
            bin.add(14); bin.add(5); bin.add(9); MysqlWireCodec.appendInt32LE(bin, 123)
            // TIME2: len=12, negative, 1 day, 02:03:04.000500 -> -26:03:04.000500
            bin.add(12); bin.add(1); MysqlWireCodec.appendInt32LE(bin, 1)
            bin.add(2); bin.add(3); bin.add(4); MysqlWireCodec.appendInt32LE(bin, 500)
            MysqlWireCodec.writeLenEncBytes(bin, byteArrayOf(0x05)) // c_bit
            MysqlWireCodec.writeLenEncBytes(bin, byteArrayOf(0xAA.toByte(), 0xBB.toByte())) // c_blob

            val row = MysqlWireCodec.parseBinaryResultSetRow(bin.toByteArray(), cols)
            expect(row.getInt("c_tiny")).toBe(-5)
            expect(row.getInt("c_utiny")).toBe(250)
            expect(row.getInt("c_short")).toBe(-300)
            expect(row.getInt("c_ushort")).toBe(65000)
            expect(row.getInt("c_long")).toBe(-100000)
            expect(row.getLong("c_ulong")).toBe(0x90000000L)
            expect(row.getLong("c_ll")).toBe(9_000_000_000_000L)
            expect(row.getFloat("c_flt")).toBe(1.5f)
            expect(row.getDouble("c_dbl")).toBe(2.25)
            expect(row.getString("c_dec")).toBe("123.45")
            expect(row.getString("c_date")).toBe("2025-11-30")
            expect(row.getString("c_dt")).toBe("2025-11-30 14:05:09.000123")
            expect(row.getString("c_time")).toBe("-26:03:04.000500")
            expect(row.getBytes("c_bit")).toEqual(byteArrayOf(0x05))
            expect(row.getBytes("c_blob")).toEqual(byteArrayOf(0xAA.toByte(), 0xBB.toByte()))
            expect(row.isNull("c_null")).toBe(true)

            // Zero-length & short binary temporal forms + NULL column type + Text row variants
            val temporalCols = listOf(
                col("n", MysqlColumnType.NULL),
                col("d0", MysqlColumnType.DATE),
                col("dt0", MysqlColumnType.DATETIME),
                col("dt4", MysqlColumnType.DATETIME),
                col("dt7", MysqlColumnType.DATETIME),
                col("t0", MysqlColumnType.TIME),
                col("t8", MysqlColumnType.TIME),
                col("f", MysqlColumnType.FLOAT),
                col("b", MysqlColumnType.BIT, MysqlColumnDefinition.BINARY_FLAG),
                col("u", MysqlColumnType.LONG, MysqlColumnDefinition.UNSIGNED_FLAG)
            )
            val tBin = mutableListOf<Byte>(0x00, 0x00, 0x00)
            tBin.add(0) // d0
            tBin.add(0) // dt0
            tBin.add(4); MysqlWireCodec.appendInt16LE(tBin, 2026); tBin.add(1); tBin.add(2) // dt4
            tBin.add(7); MysqlWireCodec.appendInt16LE(tBin, 2026); tBin.add(1); tBin.add(2); tBin.add(3); tBin.add(4); tBin.add(5) // dt7
            tBin.add(0) // t0
            tBin.add(8); tBin.add(0); MysqlWireCodec.appendInt32LE(tBin, 0); tBin.add(9); tBin.add(8); tBin.add(7) // t8
            tBin.addAll(ByteArray(4).toList()) // f=0.0
            MysqlWireCodec.writeLenEncBytes(tBin, byteArrayOf(1)) // b
            MysqlWireCodec.appendInt32LE(tBin, 42) // u
            val tRow = MysqlWireCodec.parseBinaryResultSetRow(tBin.toByteArray(), temporalCols)
            expect(tRow.getString("d0")).toBe("0000-00-00")
            expect(tRow.getString("dt0")).toBe("0000-00-00 00:00:00")
            expect(tRow.getString("dt4")).toBe("2026-01-02 00:00:00")
            expect(tRow.getString("dt7")).toBe("2026-01-02 03:04:05")
            expect(tRow.getString("t0")).toBe("00:00:00")
            expect(tRow.getString("t8")).toBe("09:08:07")

            // Text ResultSet row across FLOAT, DOUBLE, BIT, UNSIGNED LONG, and fallback types
            val textRowBytes = mutableListOf<Byte>()
            textRowBytes.add(0xFB.toByte()) // n = NULL
            MysqlWireCodec.writeLenEncString(textRowBytes, "2026-01-02")
            MysqlWireCodec.writeLenEncString(textRowBytes, "2026-01-02 00:00:00")
            MysqlWireCodec.writeLenEncString(textRowBytes, "2026-01-02 00:00:00")
            MysqlWireCodec.writeLenEncString(textRowBytes, "2026-01-02 03:04:05")
            MysqlWireCodec.writeLenEncString(textRowBytes, "00:00:00")
            MysqlWireCodec.writeLenEncString(textRowBytes, "09:08:07")
            MysqlWireCodec.writeLenEncString(textRowBytes, "3.25")
            MysqlWireCodec.writeLenEncBytes(textRowBytes, byteArrayOf(0x07))
            MysqlWireCodec.writeLenEncString(textRowBytes, "3000000000")
            val textRow = MysqlWireCodec.parseTextResultSetRow(textRowBytes.toByteArray(), temporalCols)
            expect(textRow.getFloat("f")).toBe(3.25f)
            expect(textRow.getLong("u")).toBe(3000000000L)
            expect(textRow.getBytes("b")).toEqual(byteArrayOf(0x07))

            expect { MysqlWireCodec.parseBinaryResultSetRow(byteArrayOf(0x01), cols) }.toThrow(MysqlException::class)

            // encodeStmtExecute across every Kotlin parameter type
            val execBytes = MysqlWireCodec.encodeStmtExecute(
                statementId = 5,
                params = listOf(
                    null, true, 1.toByte(), 2.toShort(), 3, 4L, 1.5f, 2.5,
                    byteArrayOf(9), KNodeBuffer.from("k"), "txt"
                )
            )
            expect(execBytes[0]).toBe(0x17.toByte())
            expect(MysqlWireCodec.readInt32LE(execBytes, 1)).toBe(5)
        }

        it("compresses and decompresses CLIENT_COMPRESS frames and validates lenenc/auth edge cases") {
            val smallPayload = byteArrayOf(0x01, 0x02, 0x03)
            val (smallFramed, _) = MysqlWireCodec.framePayload(smallPayload, 0)
            val (smallComp, seq1) = MysqlWireCodec.frameCompressedPayload(smallFramed, 0)
            expect(seq1).toBe(1)
            expect(MysqlWireCodec.readUInt24LE(smallComp, 4)).toBe(0) // uncompressed length 0 when <50B

            val compressible = ("SELECT 'hello-compression';".repeat(20)).encodeToByteArray()
            val (bigFramed, _) = MysqlWireCodec.framePayload(compressible, 1)
            val (bigComp, seq2) = MysqlWireCodec.frameCompressedPayload(bigFramed, 1)
            expect(seq2).toBe(2)
            expect(MysqlWireCodec.readUInt24LE(bigComp, 4)).toBe(bigFramed.size)

            val assembler = MysqlWireCodec.CompressedFrameAssembler()
            assembler.feed(smallComp)
            assembler.feed(bigComp)
            expect(assembler.nextPacket()?.payload).toEqual(smallPayload)
            expect(assembler.nextPacket()?.payload).toEqual(compressible)
            expect(assembler.nextPacket()).toBeNull()

            // Lenenc NULL & error cases
            expect(MysqlWireCodec.readLenEncIntOrNull(byteArrayOf(0xFB.toByte()), 0)).toEqual(null to 1)
            expect { MysqlWireCodec.readLenEncIntOrNull(ByteArray(0), 0) }.toThrow(MysqlException::class)
            expect { MysqlWireCodec.readLenEncBytes(byteArrayOf(5, 1, 2), 0) }.toThrow(MysqlException::class)

            // AuthHandler plugin coverage
            val scramble = ByteArray(20) { (it + 1).toByte() }
            expect(MysqlAuthHandler.computeInitialResponse("mysql_clear_password", "pw", scramble))
                .toEqual("pw\u0000".encodeToByteArray())
            expect(MysqlAuthHandler.computeInitialResponse("sha256_password", "pw", scramble))
                .toEqual("pw\u0000".encodeToByteArray())
            expect(MysqlAuthHandler.computeInitialResponse("unknown_plugin", "pw", scramble))
                .toEqual(MysqlAuthHandler.computeCachingSha2Scramble("pw", scramble))
            expect { MysqlAuthHandler.parseRsaPublicKeyPem("invalid pem") }.toThrow(MysqlException::class)
        }
    }

    describe("MysqlRow accessors and MysqlStreamingQuery backpressure, Flow, and NDJSON") {
        it("supports case-insensitive lookup, coercions, equality, and unknown column errors") {
            val cols = listOf(
                MysqlColumnDefinition("def", "db", "t", "t", "UserId", "UserId", 63, 11, MysqlColumnType.LONG, 0, 0),
                MysqlColumnDefinition("def", "db", "t", "t", "Flag", "Flag", 63, 1, MysqlColumnType.TINY, 0, 0),
                MysqlColumnDefinition("def", "db", "t", "t", "Raw", "Raw", 63, 16, MysqlColumnType.BLOB, MysqlColumnDefinition.BINARY_FLAG, 0)
            )
            val row1 = MysqlRow(cols, listOf(42, true, byteArrayOf(1, 2)))
            val row2 = MysqlRow(cols, listOf(42, true, byteArrayOf(1, 2)))

            expect(row1 == row2).toBe(true)
            expect(row1.hashCode()).toBe(row2.hashCode())
            expect(row1["userid"]).toBe(42)
            expect(row1.getInt("USERID")).toBe(42)
            expect(row1.getLong("userid")).toBe(42L)
            expect(row1.getFloat("userid")).toBe(42f)
            expect(row1.getDouble("userid")).toBe(42.0)
            expect(row1.getString("userid")).toBe("42")
            expect(row1.getBoolean("flag")).toBe(true)
            expect(row1.getInt("flag")).toBe(1)
            expect(row1.getLong("flag")).toBe(1L)
            expect(row1.getBytes("raw")).toEqual(byteArrayOf(1, 2))
            expect(row1.getBoolean("raw")).toBe(true)
            expect(row1.toMap()["UserId"]).toBe(42)
            expect(row1.toString()).toContain("UserId")
            expect(row1 == MysqlRow(cols, listOf(42, true, byteArrayOf(1, 3)))).toBe(false)
            expect { row1["missing_col"] }.toThrow(MysqlException::class)

            val strRow = MysqlRow(cols, listOf("1.5", "false", "bad"))
            expect(strRow.getFloat(0)).toBe(1.5f)
            expect(strRow.getDouble(0)).toBe(1.5)
            expect(strRow.getBoolean(1)).toBe(false)
            expect(strRow.getInt(2)).toBeNull()
            expect(strRow.getLong(2)).toBeNull()
            expect(strRow.getFloat(2)).toBeNull()
            expect(strRow.getDouble(2)).toBeNull()
            expect(strRow.getBytes(0)).toEqual("1.5".encodeToByteArray())
        }

        it("emits error events and escapes JSON control characters in NdjsonReadable") {
            val errLoop = KNodeEventLoop()
            val errStream = MysqlStreamingQuery(errLoop, {}, {})
            var caughtErr: Throwable? = null
            var ndjsonErr: Throwable? = null
            errLoop.withCurrent {
                val ndj = errStream.toNdjsonReadable()
                ndj.onError { ndjsonErr = it }
                errStream.onError { caughtErr = it }
                errStream.completion.catchError { MysqlResultSet() }
                errStream.dispatchError(MysqlException("boom"))
                errStream.dispatchError(MysqlException("ignored-second"))
            }
            errLoop.run()
            expect(caughtErr?.message).toBe("boom")
            expect(ndjsonErr?.message).toBe("boom")

            val escLoop = KNodeEventLoop()
            val escStream = MysqlStreamingQuery(escLoop, {}, {})
            val cols = listOf(
                MysqlColumnDefinition("def", "db", "t", "t", "s", "s", 255, 64, MysqlColumnType.VAR_STRING, 0, 0),
                MysqlColumnDefinition("def", "db", "t", "t", "n", "n", 63, 11, MysqlColumnType.LONG, 0, 0),
                MysqlColumnDefinition("def", "db", "t", "t", "b", "b", 63, 1, MysqlColumnType.TINY, 0, 0)
            )
            val lines = StringBuilder()
            escLoop.withCurrent {
                val ndj = escStream.toNdjsonReadable()
                ndj.onData { buf -> lines.append(buf.toString(KNodeBufferEncoding.UTF8)) }
                escStream.dispatchRow(MysqlRow(cols, listOf("\"a\"\\b\r\t\u0001", 7, true)))
                escStream.dispatchComplete(MysqlResultSet(columns = cols))
            }
            escLoop.run()
            expect(lines.toString()).toContain("\\\"a\\\"\\\\b\\r\\t\\u0001")
            expect(lines.toString()).toContain("\"b\":true")
        }

        it("emits columns/rows/result/end, handles pause/resume, asFlow, and NDJSON projection") {
            val loop = KNodeEventLoop()
            var pauseCalls = 0
            var resumeCalls = 0
            val stream = MysqlStreamingQuery(
                eventLoop = loop,
                onPauseTransport = { pauseCalls++ },
                onResumeTransport = { resumeCalls++ }
            )
            val cols = listOf(
                MysqlColumnDefinition("def", "db", "t", "t", "name", "name", 255, 64, MysqlColumnType.VAR_STRING, 0, 0),
                MysqlColumnDefinition("def", "db", "t", "t", "bin", "bin", 63, 16, MysqlColumnType.BLOB, MysqlColumnDefinition.BINARY_FLAG, 0)
            )
            val rowA = MysqlRow(cols, listOf("line\n1", byteArrayOf(1, 2, 3)))
            val rowB = MysqlRow(cols, listOf(null, byteArrayOf(4)))

            val ndjson = stream.toNdjsonReadable()
            val collectedNdjson = StringBuilder()
            var gotCols: List<MysqlColumnDefinition>? = null
            var ended = false

            val flowRows = coroutineScope {
                val flowDeferred = async(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                    stream.asFlow().toList()
                }
                loop.withCurrent {
                    stream.onColumns { gotCols = it }
                    stream.onEnd { ended = true }

                    stream.pause()
                    expect(stream.isPaused).toBe(true)
                    expect(pauseCalls).toBe(1)
                    stream.resume()
                    expect(stream.isPaused).toBe(false)
                    expect(resumeCalls).toBe(1)

                    ndjson.onData { buf -> collectedNdjson.append(buf.toString(KNodeBufferEncoding.UTF8)) }

                    stream.dispatchColumns(cols)
                    stream.dispatchRow(rowA)
                    stream.dispatchRow(rowB)
                    val finalRs = MysqlResultSet(columns = cols, rows = listOf(rowA, rowB))
                    stream.dispatchResult(finalRs)
                    stream.dispatchComplete(finalRs)
                }
                loop.run()
                flowDeferred.await()
            }

            expect(pauseCalls).toBe(1)
            expect(resumeCalls).toBeGreaterThanOrEqual(1)
            expect(gotCols).toEqual(cols)
            expect(ended).toBe(true)
            expect(flowRows).toHaveLength(2)
            expect(collectedNdjson.toString()).toContain("line\\n1")
            expect(collectedNdjson.toString()).toContain("\"name\":null")
        }
    }
}
