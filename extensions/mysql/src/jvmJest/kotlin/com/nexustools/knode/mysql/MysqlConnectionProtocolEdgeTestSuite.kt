package com.nexustools.knode.mysql

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.promise.KNodePromise

private class EdgeMockMysqlServer(
    private val loop: KNodeEventLoop,
    private val advertiseDeprecateEof: Boolean = true,
    private val advertiseCompress: Boolean = false,
    private val authPlugin: String = "mysql_native_password",
    private val switchToNativeOnLogin: Boolean = false,
    private val fullAuthPublicKeyPem: String? = null
) {
    private val server = KNodeNet.createServer { sock -> handleClient(sock) }
    val commands = mutableListOf<String>()
    private var connCounter = 1L

    suspend fun listen(): Int {
        val res = KNodePromise.withResolvers<Int>(loop)
        server.onListening { res.resolve(server.address()!!.port) }
        server.onError { err -> res.reject(err) }
        server.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
        return res.promise.await()
    }

    suspend fun close() {
        server.close().await()
    }

    private fun handleClient(sock: KNodeDuplex) {
        val connId = connCounter++
        val scramble = ByteArray(20) { (it + 5).toByte() }
        var caps = MysqlCapabilities.CLIENT_LONG_PASSWORD or
            MysqlCapabilities.CLIENT_PROTOCOL_41 or
            MysqlCapabilities.CLIENT_TRANSACTIONS or
            MysqlCapabilities.CLIENT_SECURE_CONNECTION or
            MysqlCapabilities.CLIENT_PLUGIN_AUTH or
            MysqlCapabilities.CLIENT_PLUGIN_AUTH_LENENC_CLIENT_DATA or
            MysqlCapabilities.CLIENT_MULTI_RESULTS or
            MysqlCapabilities.CLIENT_PS_MULTI_RESULTS or
            MysqlCapabilities.CLIENT_CONNECT_WITH_DB
        if (advertiseDeprecateEof) caps = caps or MysqlCapabilities.CLIENT_DEPRECATE_EOF
        if (advertiseCompress) caps = caps or MysqlCapabilities.CLIENT_COMPRESS

        val hs = buildHandshakeV10(connId, scramble, caps, authPlugin)
        val (hsFrame, _) = MysqlWireCodec.framePayload(hs, 0)
        sock.write(KNodeBuffer.wrap(hsFrame))

        val rawAssembler = MysqlWireCodec.FrameAssembler()
        val compAssembler = MysqlWireCodec.CompressedFrameAssembler()
        var compressionActive = false
        var compSeq = 0
        var stage = 0 // 0=handshakeResp, 1=authSwitchResp, 2=command

        fun sendPayload(payload: ByteArray, seq: Int) {
            val (framed, _) = MysqlWireCodec.framePayload(payload, seq)
            if (compressionActive) {
                val (comp, nextComp) = MysqlWireCodec.frameCompressedPayload(framed, compSeq)
                compSeq = nextComp
                sock.write(KNodeBuffer.wrap(comp))
            } else {
                sock.write(KNodeBuffer.wrap(framed))
            }
        }

        fun sendOk(seq: Int, statusFlags: Int = MysqlCapabilities.SERVER_STATUS_AUTOCOMMIT, affected: Long = 0L) {
            val out = mutableListOf<Byte>(0x00)
            MysqlWireCodec.writeLenEncInt(out, affected)
            MysqlWireCodec.writeLenEncInt(out, 0L)
            MysqlWireCodec.appendInt16LE(out, statusFlags)
            MysqlWireCodec.appendInt16LE(out, 0)
            sendPayload(out.toByteArray(), seq)
        }

        fun sendEndOfRows(seq: Int, statusFlags: Int = MysqlCapabilities.SERVER_STATUS_AUTOCOMMIT) {
            if (advertiseDeprecateEof) {
                val out = mutableListOf<Byte>(0xFE.toByte())
                MysqlWireCodec.writeLenEncInt(out, 0L)
                MysqlWireCodec.writeLenEncInt(out, 0L)
                MysqlWireCodec.appendInt16LE(out, statusFlags)
                MysqlWireCodec.appendInt16LE(out, 0)
                sendPayload(out.toByteArray(), seq)
            } else {
                val out = mutableListOf<Byte>(0xFE.toByte())
                MysqlWireCodec.appendInt16LE(out, 0)
                MysqlWireCodec.appendInt16LE(out, statusFlags)
                sendPayload(out.toByteArray(), seq)
            }
        }

        fun sendErr(seq: Int, code: Int, state: String, msg: String) {
            val out = mutableListOf<Byte>(0xFF.toByte())
            MysqlWireCodec.appendInt16LE(out, code)
            out.add('#'.code.toByte())
            for (b in state.encodeToByteArray()) out.add(b)
            for (b in msg.encodeToByteArray()) out.add(b)
            sendPayload(out.toByteArray(), seq)
        }

        fun sendColumnDef(name: String, type: MysqlColumnType, seq: Int) {
            val out = mutableListOf<Byte>()
            MysqlWireCodec.writeLenEncString(out, "def")
            MysqlWireCodec.writeLenEncString(out, "db")
            MysqlWireCodec.writeLenEncString(out, "t")
            MysqlWireCodec.writeLenEncString(out, "t")
            MysqlWireCodec.writeLenEncString(out, name)
            MysqlWireCodec.writeLenEncString(out, name)
            MysqlWireCodec.writeLenEncInt(out, 0x0C)
            MysqlWireCodec.appendInt16LE(out, 63)
            MysqlWireCodec.appendInt32LE(out, 255)
            out.add(type.code.toByte())
            MysqlWireCodec.appendInt16LE(out, 0)
            out.add(0)
            MysqlWireCodec.appendInt16LE(out, 0)
            sendPayload(out.toByteArray(), seq)
        }

        fun processCommand(pkt: MysqlWirePacket) {
            compSeq = 0
            val p = pkt.payload
            when (val cmd = p[0].toInt() and 0xFF) {
                0x0E -> {
                    commands.add("PING")
                    sendOk(1)
                }
                0x01 -> {
                    commands.add("QUIT")
                    sock.close()
                }
                0x02 -> {
                    val db = p.decodeToString(1, p.size)
                    commands.add("INIT_DB:$db")
                    sendOk(1)
                }
                0x1F -> {
                    commands.add("RESET_CONN")
                    sendOk(1)
                }
                0x11 -> {
                    val (newUser, _) = MysqlWireCodec.readNullTerminatedString(p, 1)
                    commands.add("CHANGE_USER:$newUser")
                    // Respond with AuthSwitchRequest then expect reply -> OK
                    val sw = mutableListOf<Byte>(0xFE.toByte())
                    MysqlWireCodec.writeNullTerminatedString(sw, "mysql_native_password")
                    for (b in scramble) sw.add(b)
                    sw.add(0)
                    stage = 1
                    sendPayload(sw.toByteArray(), 1)
                }
                0x03 -> {
                    val sql = p.decodeToString(1, p.size)
                    commands.add("QUERY:$sql")
                    when {
                        sql == "ERR_SYNTAX" -> sendErr(1, 1064, "42000", "Bad SQL syntax")
                        sql == "LOCAL_INFILE" -> sendPayload(byteArrayOf(0xFB.toByte(), 'x'.code.toByte()), 1)
                        sql == "MULTI_RS" -> {
                            // First result set with SERVER_MORE_RESULTS_EXISTS (0x0008)
                            var seq = 1
                            sendPayload(byteArrayOf(1), seq++)
                            sendColumnDef("a", MysqlColumnType.LONG, seq++)
                            if (!advertiseDeprecateEof) sendEndOfRows(seq++)
                            val r1 = mutableListOf<Byte>()
                            MysqlWireCodec.writeLenEncString(r1, "10")
                            sendPayload(r1.toByteArray(), seq++)
                            sendEndOfRows(
                                seq++,
                                MysqlCapabilities.SERVER_STATUS_AUTOCOMMIT or MysqlCapabilities.SERVER_MORE_RESULTS_EXISTS
                            )
                            // Second result set
                            sendPayload(byteArrayOf(1), seq++)
                            sendColumnDef("b", MysqlColumnType.VAR_STRING, seq++)
                            if (!advertiseDeprecateEof) sendEndOfRows(seq++)
                            val r2 = mutableListOf<Byte>()
                            MysqlWireCodec.writeLenEncString(r2, "second")
                            sendPayload(r2.toByteArray(), seq++)
                            sendEndOfRows(seq)
                        }
                        sql.startsWith("SELECT") -> {
                            var seq = 1
                            sendPayload(byteArrayOf(1), seq++)
                            sendColumnDef("val", MysqlColumnType.VAR_STRING, seq++)
                            if (!advertiseDeprecateEof) sendEndOfRows(seq++)
                            val r = mutableListOf<Byte>()
                            MysqlWireCodec.writeLenEncString(r, "row-ok")
                            sendPayload(r.toByteArray(), seq++)
                            sendEndOfRows(seq)
                        }
                        else -> sendOk(1, affected = 1L)
                    }
                }
                0x16 -> {
                    val sql = p.decodeToString(1, p.size)
                    commands.add("PREPARE:$sql")
                    if (sql == "PREPARE_ERR") {
                        sendErr(1, 1146, "42S02", "Table missing on prepare")
                        return
                    }
                    var seq = 1
                    val prepOk = ByteArray(12)
                    prepOk[0] = 0x00
                    MysqlWireCodec.writeUInt32LE(prepOk, 1, 12)
                    prepOk[5] = 1; prepOk[7] = 1
                    sendPayload(prepOk, seq++)
                    sendColumnDef("?", MysqlColumnType.LONG, seq++)
                    if (!advertiseDeprecateEof) sendEndOfRows(seq++)
                    sendColumnDef("id", MysqlColumnType.LONG, seq++)
                    if (!advertiseDeprecateEof) sendEndOfRows(seq)
                }
                0x17 -> {
                    val arg = MysqlWireCodec.readInt32LE(p, p.size - 4)
                    commands.add("EXEC:$arg")
                    var seq = 1
                    sendPayload(byteArrayOf(1), seq++)
                    sendColumnDef("id", MysqlColumnType.LONG, seq++)
                    if (!advertiseDeprecateEof) sendEndOfRows(seq++)
                    val row = mutableListOf<Byte>(0x00, 0x00)
                    MysqlWireCodec.appendInt32LE(row, arg)
                    sendPayload(row.toByteArray(), seq++)
                    sendEndOfRows(seq)
                }
                0x1A -> {
                    commands.add("STMT_RESET")
                    sendOk(1)
                }
                0x19 -> commands.add("STMT_CLOSE")
                else -> sendOk(1)
            }
        }

        lateinit var sub: KNodeDisposable
        sub = sock.onData { buf ->
            val bytes = buf.toByteArray()
            if (compressionActive) compAssembler.feed(bytes) else rawAssembler.feed(bytes)
            while (true) {
                val pkt = if (compressionActive) compAssembler.nextPacket() else rawAssembler.nextPacket()
                if (pkt == null) break
                val nextSeq = (pkt.sequenceId + 1) and 0xFF
                when (stage) {
                    0 -> {
                        val clientCaps = MysqlWireCodec.readInt32LE(pkt.payload, 0)
                        val useComp = advertiseCompress &&
                            MysqlCapabilities.hasFlag(clientCaps, MysqlCapabilities.CLIENT_COMPRESS)
                        if (switchToNativeOnLogin) {
                            stage = 1
                            val sw = mutableListOf<Byte>(0xFE.toByte())
                            MysqlWireCodec.writeNullTerminatedString(sw, "mysql_native_password")
                            for (b in scramble) sw.add(b)
                            sw.add(0)
                            sendPayload(sw.toByteArray(), nextSeq)
                        } else if (authPlugin == "caching_sha2_password") {
                            if (fullAuthPublicKeyPem != null) {
                                stage = 10
                                sendPayload(byteArrayOf(0x01, 0x04), nextSeq)
                            } else {
                                stage = 2
                                sendPayload(byteArrayOf(0x01, 0x03), nextSeq)
                                sendOk(nextSeq + 1)
                            }
                            if (useComp) {
                                compressionActive = true
                                val rem = rawAssembler.drainUnconsumed()
                                if (rem.isNotEmpty()) compAssembler.feed(rem)
                            }
                        } else if (authPlugin == "sha256_password") {
                            stage = 10
                            val pktBytes = byteArrayOf(0x01) + (fullAuthPublicKeyPem ?: "").encodeToByteArray() + byteArrayOf(0x00)
                            sendPayload(pktBytes, nextSeq)
                        } else {
                            stage = 2
                            sendOk(nextSeq)
                            if (useComp) {
                                compressionActive = true
                                val rem = rawAssembler.drainUnconsumed()
                                if (rem.isNotEmpty()) compAssembler.feed(rem)
                            }
                        }
                    }
                    1 -> {
                        stage = 2
                        compSeq = 1
                        sendOk(nextSeq)
                        if (advertiseCompress) {
                            compressionActive = true
                        }
                    }
                    10 -> {
                        if (pkt.payload.size == 1 && (pkt.payload[0] == 0x01.toByte() || pkt.payload[0] == 0x02.toByte())) {
                            stage = 11
                            val pem = fullAuthPublicKeyPem.orEmpty()
                            sendPayload(byteArrayOf(0x01) + pem.encodeToByteArray() + byteArrayOf(0x00), nextSeq)
                        } else {
                            stage = 2
                            sendOk(nextSeq)
                        }
                    }
                    11 -> {
                        stage = 2
                        sendOk(nextSeq)
                    }
                    else -> processCommand(pkt)
                }
            }
        }
    }

    private fun buildHandshakeV10(connId: Long, scramble: ByteArray, caps: Int, plugin: String): ByteArray {
        val out = mutableListOf<Byte>(10)
        MysqlWireCodec.writeNullTerminatedString(out, "8.4.0-edge")
        MysqlWireCodec.appendInt32LE(out, connId.toInt())
        for (i in 0 until 8) out.add(scramble[i])
        out.add(0)
        MysqlWireCodec.appendInt16LE(out, caps and 0xFFFF)
        out.add(MysqlCharset.UTF8MB4_0900_AI_CI.id.toByte())
        MysqlWireCodec.appendInt16LE(out, MysqlCapabilities.SERVER_STATUS_AUTOCOMMIT)
        MysqlWireCodec.appendInt16LE(out, (caps ushr 16) and 0xFFFF)
        out.add(21)
        for (i in 0 until 10) out.add(0)
        for (i in 8 until 20) out.add(scramble[i])
        out.add(0)
        MysqlWireCodec.writeNullTerminatedString(out, plugin)
        return out.toByteArray()
    }
}

@JestSuite
val mysqlConnectionProtocolEdgeSuite: JestSuiteNode = jestSuite("MysqlConnectionProtocolEdge") {
    describe("Compressed protocol, AuthSwitchRequest, multi-results, savepoints, prepared statements, and SQL errors") {
        it("negotiates CLIENT_COMPRESS, AuthSwitchRequest, changeUser, selectDatabase, resetConnection, and multi-result sets", timeoutMs = 30_000L) {
            val loop = KNodeEventLoop.current()
            val mock = EdgeMockMysqlServer(
                loop = loop,
                advertiseDeprecateEof = false,
                advertiseCompress = true,
                authPlugin = "caching_sha2_password",
                switchToNativeOnLogin = true
            )
            val port = mock.listen()
            try {
                val conn = MysqlConnection(
                    options = MysqlConnectOptions(
                        host = "127.0.0.1",
                        port = port,
                        user = "u1",
                        password = "pw1",
                        compress = true,
                        security = MysqlSecurityMode.DISABLED
                    ),
                    eventLoop = loop
                )
                conn.connectAwait()
                expect(conn.isCompressionActive).toBe(true)
                conn.pingAwait()
                conn.selectDatabaseAwait("analytics")
                conn.resetConnectionAwait()
                conn.changeUserAwait("u2", "pw2", "billing")

                val multi = conn.queryAwait("MULTI_RS")
                expect(multi.rows[0].getInt("a")).toBe(10)
                expect(multi.moreResults).toHaveLength(1)
                expect(multi.moreResults[0].rows[0].getString("b")).toBe("second")

                // SQL error mapping & LOCAL INFILE rejection
                expect.suspending { conn.queryAwait("ERR_SYNTAX") }.rejects.toThrow("Bad SQL syntax")
                expect.suspending { conn.queryAwait("LOCAL_INFILE") }.rejects.toThrow("LOCAL INFILE")

                // Explicit transaction with savepoint & commit
                val tx = conn.beginTransactionAwait()
                tx.savepointAwait("sp1")
                tx.queryAwait("INSERT INTO t VALUES (1)")
                tx.rollbackToAwait("sp1")
                tx.releaseSavepointAwait("sp1")
                tx.commitAwait()
                expect(tx.isCommitted).toBe(true)
                expect(tx.isActive).toBe(false)
                expect(tx.query("SELECT 1")).rejects.toThrow("no longer active")
                expect(tx.commit()).rejects.toThrow("already finished")
                tx.rollbackAwait() // idempotent no-op after commit

                // Prepared statement reset, stream, and closed guards
                val stmt = conn.prepareAwait("SELECT ?")
                val stmtRes = stmt.executeAwait(77)
                expect(stmtRes.rows[0].getInt("id")).toBe(77)
                val streamed = mutableListOf<Int>()
                val execStream = stmt.executeStream(listOf(88))
                execStream.onRow { r -> streamed.add(r.getInt("id")!!) }
                execStream.awaitCompletion()
                expect(streamed).toEqual(listOf(88))
                stmt.resetAwait()
                stmt.closeAwait()
                expect(stmt.isClosed).toBe(true)
                expect(stmt.execute(1)).rejects.toThrow("already closed")
                expect(stmt.reset()).rejects.toThrow("already closed")

                // Connection executeStream & escape/formatSql helpers
                val connStreamed = mutableListOf<Int>()
                val cs = conn.executeStream("SELECT ?", listOf(99))
                cs.onRow { r -> connStreamed.add(r.getInt("id")!!) }
                cs.awaitCompletion()
                expect(connStreamed).toEqual(listOf(99))

                expect(conn.escapeIdentifier("a`b")).toBe("`a``b`")
                expect(
                    conn.formatSql(
                        "/* ? */ SELECT ? -- ?\n, ?, ?, ?",
                        listOf(null, true, byteArrayOf(0x0A, 0xFF.toByte()), "a'b")
                    )
                ).toContain("X'0aff'")
                expect { conn.escape(Double.NaN) }.toThrow(MysqlException::class)
                expect { conn.formatSql("SELECT ?, ?", listOf(1)) }.toThrow(MysqlException::class)

                conn.endAwait()
                expect(mock.commands).toContain("INIT_DB:analytics")
                expect(mock.commands).toContain("RESET_CONN")
                expect(mock.commands).toContain("CHANGE_USER:u2")
                expect(mock.commands).toContain("STMT_RESET")
                expect(mock.commands).toContain("STMT_CLOSE")
                expect(mock.commands).toContain("QUIT")
            } finally {
                mock.close()
            }
        }

        it("supports MysqlPool withConnection, queryStream, transaction, and acquireTimeoutMs", timeoutMs = 30_000L) {
            val loop = KNodeEventLoop.current()
            val mock = EdgeMockMysqlServer(loop = loop, authPlugin = "caching_sha2_password")
            val port = mock.listen()
            try {
                val pool = MysqlPool(
                    options = MysqlConnectOptions(
                        host = "127.0.0.1",
                        port = port,
                        user = "pool",
                        password = "pw",
                        security = MysqlSecurityMode.DISABLED,
                        maxConnections = 1,
                        queueLimit = 2,
                        acquireTimeoutMs = 80L,
                        testOnBorrow = true
                    ),
                    eventLoop = loop
                )
                val rs = pool.queryAwait("SELECT 1")
                expect(rs.rows[0].getString("val")).toBe("row-ok")

                val execRs = pool.executeAwait("SELECT ?", listOf(55))
                expect(execRs.rows[0].getInt("id")).toBe(55)

                val streamed = mutableListOf<String>()
                val pq = pool.queryStream("SELECT 1")
                pq.onRow { r -> streamed.add(r.getString("val")!!) }
                pq.awaitCompletion()
                expect(streamed).toEqual(listOf("row-ok"))

                val txVal = pool.transaction { tx ->
                    tx.queryAwait("SELECT 1").rows[0].getString("val")!!
                }
                expect(txVal).toBe("row-ok")

                // Hold the single connection while a waiter times out
                val lease = pool.acquireAwait()
                expect(pool.getConnection()).rejects.toThrow("Timed out")
                lease.release()
                lease.release() // idempotent

                pool.endAwait()
                expect(pool.isClosed).toBe(true)
                expect(pool.getConnection()).rejects.toThrow("pool is closed")
            } finally {
                mock.close()
            }
        }

        it("covers caching_sha2_password full RSA auth, serverRsaPublicKeyPem, SSL capability error, PREPARE_ERR, transaction rollback, and destroyAwait", timeoutMs = 30_000L) {
            val loop = KNodeEventLoop.current()
            val kp = KNodeCrypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048)).await()
            val mock = EdgeMockMysqlServer(
                loop = loop,
                authPlugin = "caching_sha2_password",
                fullAuthPublicKeyPem = kp.publicKeyPem
            )
            val port = mock.listen()
            try {
                // 1. allowPublicKeyRetrieval = false throws clear security guidance
                val disallowed = MysqlConnection(
                    MysqlConnectOptions(host = "127.0.0.1", port = port, user = "u", password = "pw", security = MysqlSecurityMode.DISABLED, allowPublicKeyRetrieval = false),
                    loop
                )
                expect.suspending { disallowed.connectAwait() }.rejects.toThrow("allowPublicKeyRetrieval")
                disallowed.destroyAwait()

                // 2. security = REQUIRED rejected when mock doesn't advertise CLIENT_SSL
                val noSsl = MysqlConnection(
                    MysqlConnectOptions(host = "127.0.0.1", port = port, user = "u", password = "pw", security = MysqlSecurityMode.REQUIRED),
                    loop
                )
                expect.suspending { noSsl.connectAwait() }.rejects.toThrow("CLIENT_SSL")
                noSsl.destroyAwait()

                // 3. caching_sha2_password full auth via allowPublicKeyRetrieval = true + PREPARE_ERR + rollback + destroy
                val conn = MysqlConnection(
                    MysqlConnectOptions(host = "127.0.0.1", port = port, user = "u", password = "pw", security = MysqlSecurityMode.DISABLED, allowPublicKeyRetrieval = true),
                    loop
                )
                var closedFired = false
                conn.onClose { closedFired = true }
                conn.connectAwait()

                expect.suspending { conn.prepareAwait("PREPARE_ERR") }.rejects.toThrow("Table missing")
                val errStream = conn.executeStream("PREPARE_ERR")
                var streamErrMsg: String? = null
                errStream.onError { e -> streamErrMsg = e.message }
                expect.suspending { errStream.awaitCompletion() }.rejects.toThrow("Table missing")
                expect(streamErrMsg).toContain("Table missing")

                expect.suspending {
                    conn.transaction<Unit> { tx ->
                        tx.queryAwait("INSERT INTO t VALUES (1)")
                        throw MysqlException("abort tx")
                    }
                }.rejects.toThrow("abort tx")
                conn.rollbackAwait()
                conn.commitAwait()
                conn.destroyAwait()
                expect(closedFired).toBe(true)

                // 4. Preset serverRsaPublicKeyPem bypasses 0x02 round-trip
                val presetConn = MysqlConnection(
                    MysqlConnectOptions(
                        host = "127.0.0.1",
                        port = port,
                        user = "u",
                        password = "pw",
                        security = MysqlSecurityMode.DISABLED,
                        serverRsaPublicKeyPem = kp.publicKeyPem
                    ),
                    loop
                )
                presetConn.connectAwait()
                presetConn.pingAwait()
                presetConn.endAwait()
            } finally {
                mock.close()
            }
        }
    }
}
