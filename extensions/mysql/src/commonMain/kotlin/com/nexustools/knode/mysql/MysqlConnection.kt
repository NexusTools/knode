package com.nexustools.knode.mysql

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.tls.KNodeTlsUpgrade
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext

/**
 * Promise- and coroutine-first MySQL 5.7 / 8.x / 8.4+ async wire client supporting HandshakeV10,
 * `SSLRequest` in-place TLS upgrades, `caching_sha2_password` (fast SHA-256 + TLS/RSA-OAEP fallback),
 * `mysql_native_password`, `>16 MiB` packet fragmentation/reassembly, compressed protocol,
 * text queries, binary prepared statements, backpressured row streaming, and transactions.
 */
open class MysqlConnection(
    val options: MysqlConnectOptions = MysqlConnectOptions(),
    val eventLoop: KNodeEventLoop = KNodeEventLoop.current()
) : KNodeEventEmitter() {
    private class CommandWaiter(
        val op: () -> Unit
    )

    private val lock = KNodePlatformLock()
    private val loopDispatcher = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            eventLoop.enqueuePendingCallback { eventLoop.withCurrent { block.run() } }
        }
    }
    private val connScope = CoroutineScope(SupervisorJob() + loopDispatcher)

    private var transport: KNodeDuplex? = null
    private val disposables = mutableListOf<KNodeDisposable>()
    private var frameAssembler = MysqlWireCodec.FrameAssembler()
    private var compressedAssembler: MysqlWireCodec.CompressedFrameAssembler? = null
    private val incomingPackets = ArrayDeque<MysqlWirePacket>()
    private var packetWaiter: KNodePromiseResolvers<MysqlWirePacket>? = null
    private var pausedWireForTls = false
    private var tlsLeftover = ByteArray(0)

    private var connectedFlag = false
    private var authenticatedFlag = false
    private var closeEmitted = false
    private var tlsActiveFlag = false
    private var compressionActiveFlag = false
    private var serverVersionValue = ""
    private var connectionIdValue = 0L
    private var serverStatusFlags = 0
    private var serverCapsFlags = 0
    private var negotiatedCapsFlags = 0
    private var compressedSeq = 0

    private var commandRunning = false
    private val commandQueue = ArrayDeque<CommandWaiter>()

    val isConnected: Boolean get() = lock.withLock { connectedFlag }
    val isAuthenticated: Boolean get() = lock.withLock { authenticatedFlag }
    val isTlsActive: Boolean get() = lock.withLock { tlsActiveFlag }
    val isCompressionActive: Boolean get() = lock.withLock { compressionActiveFlag }
    val serverVersion: String get() = lock.withLock { serverVersionValue }
    val connectionId: Long get() = lock.withLock { connectionIdValue }
    val serverStatus: Int get() = lock.withLock { serverStatusFlags }
    val serverCapabilities: Int get() = lock.withLock { serverCapsFlags }
    val negotiatedCapabilities: Int get() = lock.withLock { negotiatedCapsFlags }

    private fun netModule(): KNodeNetModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.NET) as? KNodeNetModule) ?: KNodeNet

    fun connect(): KNodePromise<MysqlConnection> {
        val resolvers = KNodePromise.withResolvers<MysqlConnection>(eventLoop)
        connScope.launch {
            try {
                val sock = connectTcpAwait()
                attachTransport(sock)
                performHandshakeAndAuth()
                lock.withLock { authenticatedFlag = true }
                emit("connect", this@MysqlConnection)
                resolvers.resolve(this@MysqlConnection)
            } catch (err: Throwable) {
                closeInternal(destroy = true)
                resolvers.reject(err)
            }
        }
        return resolvers.promise
    }

    suspend fun connectAwait(): MysqlConnection = connect().await()

    fun ping(): KNodePromise<Unit> = enqueueCommand("COM_PING") {
        compressedSeq = 0
        sendPacket(byteArrayOf(0x0E), 0)
        val resp = readPacketAwait(options.queryTimeoutMs)
        when (resp.headerByte(0)) {
            0x00 -> updateStatusFromOk(MysqlWireCodec.parseOkPacket(resp.payload, negotiatedCapsFlags))
            0xFF -> throw errToException(MysqlWireCodec.parseErrPacket(resp.payload, negotiatedCapsFlags))
            else -> throw MysqlException("Unexpected response to COM_PING: 0x${resp.headerByte(0).toString(16)}")
        }
    }

    suspend fun pingAwait(): Unit = ping().await()

    fun selectDatabase(database: String): KNodePromise<Unit> = enqueueCommand("COM_INIT_DB") {
        compressedSeq = 0
        val dbBytes = database.encodeToByteArray()
        val cmd = ByteArray(1 + dbBytes.size)
        cmd[0] = 0x02 // COM_INIT_DB
        dbBytes.copyInto(cmd, 1)
        sendPacket(cmd, 0)
        val resp = readPacketAwait(options.queryTimeoutMs)
        when (resp.headerByte(0)) {
            0x00 -> updateStatusFromOk(MysqlWireCodec.parseOkPacket(resp.payload, negotiatedCapsFlags))
            0xFF -> throw errToException(MysqlWireCodec.parseErrPacket(resp.payload, negotiatedCapsFlags))
            else -> throw MysqlException("Unexpected response to COM_INIT_DB: 0x${resp.headerByte(0).toString(16)}")
        }
    }

    suspend fun selectDatabaseAwait(database: String): Unit = selectDatabase(database).await()

    fun query(sql: String): KNodePromise<MysqlResultSet> = enqueueCommand("COM_QUERY") {
        compressedSeq = 0
        val sqlBytes = sql.encodeToByteArray()
        val cmd = ByteArray(1 + sqlBytes.size)
        cmd[0] = 0x03 // COM_QUERY
        sqlBytes.copyInto(cmd, 1)
        sendPacket(cmd, 0)
        readAllResultSets(binaryMode = false, stream = null)
    }

    fun query(sql: String, params: List<Any?>): KNodePromise<MysqlResultSet> =
        query(formatSql(sql, params))

    suspend fun queryAwait(sql: String): MysqlResultSet = query(sql).await()

    suspend fun queryAwait(sql: String, params: List<Any?>): MysqlResultSet = query(sql, params).await()

    fun queryStream(sql: String): MysqlStreamingQuery {
        val stream = MysqlStreamingQuery(
            eventLoop = eventLoop,
            onPauseTransport = { lock.withLock { transport?.pause() } },
            onResumeTransport = { lock.withLock { transport?.resume() } }
        )
        enqueueCommand("COM_QUERY_STREAM") {
            try {
                compressedSeq = 0
                val sqlBytes = sql.encodeToByteArray()
                val cmd = ByteArray(1 + sqlBytes.size)
                cmd[0] = 0x03 // COM_QUERY
                sqlBytes.copyInto(cmd, 1)
                sendPacket(cmd, 0)
                val finalRs = readAllResultSets(binaryMode = false, stream = stream)
                stream.dispatchComplete(finalRs)
            } catch (err: Throwable) {
                stream.dispatchError(err)
                throw err
            }
        }.catchError { /* already emitted to stream */ }
        return stream
    }

    fun prepare(sql: String): KNodePromise<MysqlPreparedStatement> = enqueueCommand("COM_STMT_PREPARE") {
        compressedSeq = 0
        val sqlBytes = sql.encodeToByteArray()
        val cmd = ByteArray(1 + sqlBytes.size)
        cmd[0] = 0x16 // COM_STMT_PREPARE
        sqlBytes.copyInto(cmd, 1)
        sendPacket(cmd, 0)

        val head = readPacketAwait(options.queryTimeoutMs)
        if (head.headerByte(0) == 0xFF) {
            throw errToException(MysqlWireCodec.parseErrPacket(head.payload, negotiatedCapsFlags))
        }
        if (head.headerByte(0) != 0x00) {
            throw MysqlException("Unexpected COM_STMT_PREPARE response header: 0x${head.headerByte(0).toString(16)}")
        }
        val prepOk = MysqlWireCodec.parseStmtPrepareOk(head.payload)
        val deprecateEof = MysqlCapabilities.hasFlag(negotiatedCapsFlags, MysqlCapabilities.CLIENT_DEPRECATE_EOF)

        val params = ArrayList<MysqlColumnDefinition>(prepOk.paramCount)
        if (prepOk.paramCount > 0) {
            for (i in 0 until prepOk.paramCount) {
                val pPkt = readPacketAwait(options.queryTimeoutMs)
                params.add(MysqlWireCodec.parseColumnDefinition41(pPkt.payload))
            }
            if (!deprecateEof) {
                val eofPkt = readPacketAwait(options.queryTimeoutMs)
                if (eofPkt.headerByte(0) == 0xFE) {
                    val eof = MysqlWireCodec.parseEofPacket(eofPkt.payload, negotiatedCapsFlags)
                    lock.withLock { serverStatusFlags = eof.statusFlags }
                }
            }
        }

        val cols = ArrayList<MysqlColumnDefinition>(prepOk.columnCount)
        if (prepOk.columnCount > 0) {
            for (i in 0 until prepOk.columnCount) {
                val cPkt = readPacketAwait(options.queryTimeoutMs)
                cols.add(MysqlWireCodec.parseColumnDefinition41(cPkt.payload))
            }
            if (!deprecateEof) {
                val eofPkt = readPacketAwait(options.queryTimeoutMs)
                if (eofPkt.headerByte(0) == 0xFE) {
                    val eof = MysqlWireCodec.parseEofPacket(eofPkt.payload, negotiatedCapsFlags)
                    lock.withLock { serverStatusFlags = eof.statusFlags }
                }
            }
        }

        MysqlPreparedStatement(
            connection = this@MysqlConnection,
            statementId = prepOk.statementId,
            sql = sql,
            parameters = params,
            columns = cols,
            eventLoop = eventLoop
        )
    }

    suspend fun prepareAwait(sql: String): MysqlPreparedStatement = prepare(sql).await()

    fun execute(sql: String, params: List<Any?> = emptyList()): KNodePromise<MysqlResultSet> =
        prepare(sql).thenCompose { stmt ->
            stmt.execute(params).finallyDo {
                stmt.close()
            }
        }

    suspend fun executeAwait(sql: String, params: List<Any?> = emptyList()): MysqlResultSet =
        execute(sql, params).await()

    fun executeStream(sql: String, params: List<Any?> = emptyList()): MysqlStreamingQuery {
        val stream = MysqlStreamingQuery(
            eventLoop = eventLoop,
            onPauseTransport = { lock.withLock { transport?.pause() } },
            onResumeTransport = { lock.withLock { transport?.resume() } }
        )
        prepare(sql).thenCompose { stmt ->
            val inner = stmt.executeStream(params)
            val d1 = inner.onColumns { cols -> stream.dispatchColumns(cols) }
            val d2 = inner.onRow { row -> stream.dispatchRow(row) }
            val d3 = inner.onResult { rs -> stream.dispatchResult(rs) }
            inner.completion.then { rs ->
                d1.dispose(); d2.dispose(); d3.dispose()
                stream.dispatchComplete(rs)
                Unit
            }.catchCompose { err ->
                d1.dispose(); d2.dispose(); d3.dispose()
                stream.dispatchError(err)
                KNodePromise.reject<Unit>(err, eventLoop)
            }.finallyDo {
                stmt.close()
            }
        }.catchError { err ->
            stream.dispatchError(err)
        }
        return stream
    }

    fun onClose(listener: () -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { listener() })

    internal fun executePreparedStatement(statementId: Int, params: List<Any?>): KNodePromise<MysqlResultSet> =
        enqueueCommand("COM_STMT_EXECUTE") {
            compressedSeq = 0
            sendPacket(MysqlWireCodec.encodeStmtExecute(statementId, params), 0)
            readAllResultSets(binaryMode = true, stream = null)
        }

    internal fun executePreparedStream(statementId: Int, params: List<Any?>): MysqlStreamingQuery {
        val stream = MysqlStreamingQuery(
            eventLoop = eventLoop,
            onPauseTransport = { lock.withLock { transport?.pause() } },
            onResumeTransport = { lock.withLock { transport?.resume() } }
        )
        enqueueCommand("COM_STMT_EXECUTE_STREAM") {
            try {
                compressedSeq = 0
                sendPacket(MysqlWireCodec.encodeStmtExecute(statementId, params), 0)
                val finalRs = readAllResultSets(binaryMode = true, stream = stream)
                stream.dispatchComplete(finalRs)
            } catch (err: Throwable) {
                stream.dispatchError(err)
                throw err
            }
        }.catchError { /* emitted to stream */ }
        return stream
    }

    internal fun resetPreparedStatement(statementId: Int): KNodePromise<Unit> =
        enqueueCommand("COM_STMT_RESET") {
            compressedSeq = 0
            val cmd = ByteArray(5)
            cmd[0] = 0x1A // COM_STMT_RESET
            MysqlWireCodec.writeUInt32LE(cmd, 1, statementId.toLong() and 0xFFFFFFFFL)
            sendPacket(cmd, 0)
            val resp = readPacketAwait(options.queryTimeoutMs)
            when (resp.headerByte(0)) {
                0x00 -> updateStatusFromOk(MysqlWireCodec.parseOkPacket(resp.payload, negotiatedCapsFlags))
                0xFF -> throw errToException(MysqlWireCodec.parseErrPacket(resp.payload, negotiatedCapsFlags))
                else -> Unit
            }
        }

    internal fun closePreparedStatement(statementId: Int): KNodePromise<Unit> =
        enqueueCommand("COM_STMT_CLOSE") {
            compressedSeq = 0
            val cmd = ByteArray(5)
            cmd[0] = 0x19 // COM_STMT_CLOSE (no server response)
            MysqlWireCodec.writeUInt32LE(cmd, 1, statementId.toLong() and 0xFFFFFFFFL)
            sendPacket(cmd, 0)
        }

    fun beginTransaction(): KNodePromise<MysqlTransaction> =
        query("START TRANSACTION").then { MysqlTransaction(this) }

    suspend fun beginTransactionAwait(): MysqlTransaction = beginTransaction().await()

    fun commit(): KNodePromise<Unit> = query("COMMIT").then { Unit }

    suspend fun commitAwait(): Unit = commit().await()

    fun rollback(): KNodePromise<Unit> = query("ROLLBACK").then { Unit }

    suspend fun rollbackAwait(): Unit = rollback().await()

    suspend fun <T> transaction(block: suspend (MysqlTransaction) -> T): T {
        val tx = beginTransactionAwait()
        return try {
            val result = block(tx)
            if (tx.isActive) {
                tx.commitAwait()
            }
            result
        } catch (err: Throwable) {
            if (tx.isActive) {
                try {
                    tx.rollbackAwait()
                } catch (rollbackErr: Exception) {
                    if (rollbackErr is CancellationException && err !is CancellationException) {
                        throw rollbackErr
                    }
                    if (listenerCount("error") > 0) {
                        emit("error", rollbackErr)
                    }
                }
            }
            throw err
        }
    }

    fun resetConnection(): KNodePromise<Unit> = enqueueCommand("COM_RESET_CONNECTION") {
        compressedSeq = 0
        sendPacket(byteArrayOf(0x1F), 0)
        val resp = readPacketAwait(options.queryTimeoutMs)
        when (resp.headerByte(0)) {
            0x00 -> updateStatusFromOk(MysqlWireCodec.parseOkPacket(resp.payload, negotiatedCapsFlags))
            0xFF -> throw errToException(MysqlWireCodec.parseErrPacket(resp.payload, negotiatedCapsFlags))
            else -> throw MysqlException("Unexpected COM_RESET_CONNECTION response")
        }
    }

    suspend fun resetConnectionAwait(): Unit = resetConnection().await()

    fun changeUser(user: String, password: String = "", database: String? = null): KNodePromise<Unit> =
        enqueueCommand("COM_CHANGE_USER") {
            compressedSeq = 0
            val out = mutableListOf<Byte>()
            out.add(0x11) // COM_CHANGE_USER
            MysqlWireCodec.writeNullTerminatedString(out, user)
            val pluginName = "mysql_native_password"
            val authData = MysqlAuthHandler.computeInitialResponse(pluginName, password, ByteArray(20))
            if (MysqlCapabilities.hasFlag(negotiatedCapsFlags, MysqlCapabilities.CLIENT_SECURE_CONNECTION)) {
                out.add(authData.size.toByte())
                for (b in authData) out.add(b)
            } else {
                for (b in authData) out.add(b)
                out.add(0)
            }
            MysqlWireCodec.writeNullTerminatedString(out, database.orEmpty())
            MysqlWireCodec.appendInt16LE(out, options.charset.id)
            if (MysqlCapabilities.hasFlag(negotiatedCapsFlags, MysqlCapabilities.CLIENT_PLUGIN_AUTH)) {
                MysqlWireCodec.writeNullTerminatedString(out, pluginName)
            }
            sendPacket(out.toByteArray(), 0)
            runAuthResponseLoop(initialPlugin = pluginName, scramble = ByteArray(20), password = password)
        }

    suspend fun changeUserAwait(user: String, password: String = "", database: String? = null): Unit =
        changeUser(user, password, database).await()

    fun escape(value: Any?): String {
        if (value == null) return "NULL"
        return when (value) {
            is Boolean -> if (value) "1" else "0"
            is Byte, is Short, is Int, is Long -> value.toString()
            is Float -> {
                if (value.isNaN() || value.isInfinite()) throw MysqlException("Cannot bind non-finite Float")
                value.toString()
            }
            is Double -> {
                if (value.isNaN() || value.isInfinite()) throw MysqlException("Cannot bind non-finite Double")
                value.toString()
            }
            is ByteArray -> formatHexLiteral(value)
            is KNodeBuffer -> formatHexLiteral(value.toByteArray())
            else -> escapeStringLiteral(value.toString())
        }
    }

    fun escapeIdentifier(identifier: String): String =
        "`" + identifier.replace("`", "``") + "`"

    fun formatSql(sql: String, params: List<Any?>): String {
        if (params.isEmpty()) return sql
        val sb = StringBuilder(sql.length + params.size * 8)
        var paramIdx = 0
        var i = 0
        var quoteChar: Char? = null
        while (i < sql.length) {
            val ch = sql[i]
            if (quoteChar != null) {
                sb.append(ch)
                if (ch == '\\' && i + 1 < sql.length && !noBackslashEscapes()) {
                    sb.append(sql[++i])
                } else if (ch == quoteChar) {
                    if (i + 1 < sql.length && sql[i + 1] == quoteChar) {
                        sb.append(sql[++i])
                    } else {
                        quoteChar = null
                    }
                }
            } else {
                when {
                    ch == '-' && i + 1 < sql.length && sql[i + 1] == '-' -> {
                        val nl = sql.indexOf('\n', i + 2)
                        val end = if (nl < 0) sql.length else nl + 1
                        sb.append(sql, i, end)
                        i = end - 1
                    }
                    ch == '/' && i + 1 < sql.length && sql[i + 1] == '*' -> {
                        val endIdx = sql.indexOf("*/", i + 2)
                        val end = if (endIdx < 0) sql.length else endIdx + 2
                        sb.append(sql, i, end)
                        i = end - 1
                    }
                    ch == '\'' || ch == '"' || ch == '`' -> {
                        quoteChar = ch
                        sb.append(ch)
                    }
                    ch == '?' -> {
                        if (paramIdx >= params.size) {
                            throw MysqlException("Too few parameters provided for SQL placeholders")
                        }
                        sb.append(escape(params[paramIdx++]))
                    }
                    else -> sb.append(ch)
                }
            }
            i++
        }
        return sb.toString()
    }

    fun end(): KNodePromise<Unit> {
        if (!isConnected) {
            closeInternal(destroy = false)
            return KNodePromise.resolve(Unit, eventLoop)
        }
        return enqueueCommand("COM_QUIT") {
            compressedSeq = 0
            sendPacket(byteArrayOf(0x01), 0)
            try {
                lock.withLock { transport }?.flush()?.await()
            } catch (err: Exception) {
                if (err is CancellationException) throw err
                if (!isBenignPeerCloseError(err) && listenerCount("error") > 0) {
                    emit("error", err)
                }
            }
            closeInternal(destroy = false)
        }.catchCompose {
            closeInternal(destroy = false)
            KNodePromise.resolve(Unit, eventLoop)
        }
    }

    suspend fun endAwait(): Unit = end().await()

    fun destroy(): KNodePromise<Unit> {
        closeInternal(destroy = true)
        return KNodePromise.resolve(Unit, eventLoop)
    }

    suspend fun destroyAwait(): Unit = destroy().await()

    private suspend fun performHandshakeAndAuth() {
        val greetingPkt = readPacketAwait(options.connectTimeoutMs)
        val handshake = MysqlWireCodec.parseHandshakeV10(greetingPkt.payload)
        lock.withLock {
            serverVersionValue = handshake.serverVersion
            connectionIdValue = handshake.connectionId
            serverStatusFlags = handshake.statusFlags
            serverCapsFlags = handshake.capabilityFlags
        }

        val serverSupportsSsl = MysqlCapabilities.hasFlag(handshake.capabilityFlags, MysqlCapabilities.CLIENT_SSL)
        val shouldUseSsl = when (options.security) {
            MysqlSecurityMode.DISABLED -> false
            MysqlSecurityMode.PREFERRED -> serverSupportsSsl
            MysqlSecurityMode.REQUIRED,
            MysqlSecurityMode.VERIFY_CA,
            MysqlSecurityMode.VERIFY_IDENTITY -> {
                if (!serverSupportsSsl) {
                    throw MysqlException("MySQL server does not advertise CLIENT_SSL capability")
                }
                true
            }
        }

        val clientCaps = MysqlCapabilities.computeClientFlags(handshake.capabilityFlags, options, shouldUseSsl)
        lock.withLock { negotiatedCapsFlags = clientCaps }

        var nextSeq = (greetingPkt.sequenceId + 1) and 0xFF
        if (shouldUseSsl) {
            val sslReq = MysqlWireCodec.encodeSslRequest(clientCaps, charsetId = options.charset.id)
            sendPacket(sslReq, nextSeq)
            nextSeq = (nextSeq + 1) and 0xFF

            val rawSock = lock.withLock { transport }
                ?: throw MysqlException("Socket closed before MySQL SSL upgrade")
            pausedWireForTls = true
            detachTransport()
            val leftover = combineLeftoverBytes()
            val tlsOpts = buildTlsConnectOptions(options)
            val upgraded = KNodeTlsUpgrade.upgradeClient(rawSock, leftover, tlsOpts, eventLoop).await()
            pausedWireForTls = false
            tlsLeftover = ByteArray(0)
            frameAssembler = MysqlWireCodec.FrameAssembler()
            attachTransport(upgraded)
            lock.withLock { tlsActiveFlag = true }
        }

        val pluginName = handshake.authPluginName
        val scramble = handshake.authPluginData
        val initialAuth = MysqlAuthHandler.computeInitialResponse(pluginName, options.password, scramble)
        val authResp = MysqlWireCodec.encodeHandshakeResponse41(
            options = options,
            clientCapabilities = clientCaps,
            authResponse = initialAuth,
            authPluginName = pluginName
        )
        sendPacket(authResp, nextSeq)
        runAuthResponseLoop(initialPlugin = pluginName, scramble = scramble, password = options.password)

        if (MysqlCapabilities.hasFlag(clientCaps, MysqlCapabilities.CLIENT_COMPRESS)) {
            lock.withLock {
                compressionActiveFlag = true
                compressedAssembler = MysqlWireCodec.CompressedFrameAssembler()
                val leftover = frameAssembler.drainUnconsumed()
                if (leftover.isNotEmpty()) {
                    compressedAssembler?.feed(leftover)
                }
            }
        }
    }

    private suspend fun runAuthResponseLoop(
        initialPlugin: String,
        scramble: ByteArray,
        password: String
    ) {
        var currentPlugin = initialPlugin
        var currentScramble = scramble
        while (true) {
            val pkt = readPacketAwait(options.connectTimeoutMs)
            val nextSeq = (pkt.sequenceId + 1) and 0xFF
            when (pkt.headerByte(0)) {
                0x00 -> {
                    updateStatusFromOk(MysqlWireCodec.parseOkPacket(pkt.payload, negotiatedCapsFlags))
                    return
                }
                0xFF -> {
                    throw errToException(MysqlWireCodec.parseErrPacket(pkt.payload, negotiatedCapsFlags))
                }
                0xFE -> {
                    val req = MysqlWireCodec.parseAuthSwitchRequest(pkt.payload)
                    currentPlugin = req.pluginName
                    currentScramble = req.pluginData
                    val switchResp = MysqlAuthHandler.computeInitialResponse(currentPlugin, password, currentScramble)
                    sendPacket(switchResp, nextSeq)
                }
                0x01 -> {
                    val more = MysqlWireCodec.parseAuthMoreData(pkt.payload)
                    handleAuthMoreData(more.data, currentPlugin, currentScramble, password, nextSeq)
                }
                else -> throw MysqlException("Unexpected MySQL auth packet 0x${pkt.headerByte(0).toString(16)}")
            }
        }
    }

    private suspend fun handleAuthMoreData(
        data: ByteArray,
        plugin: String,
        scramble: ByteArray,
        password: String,
        nextSeq: Int
    ) {
        if (plugin == "caching_sha2_password" && data.isNotEmpty()) {
            val subCode = data[0].toInt() and 0xFF
            if (subCode == 0x03) {
                return // fast_auth_success -> wait for OK packet on next loop iteration
            }
            if (subCode == 0x04) {
                sendFullAuthCredentials(plugin, scramble, password, nextSeq)
                return
            }
        }
        val asText = data.decodeToString().trimEnd('\u0000')
        if (asText.contains("-----BEGIN ")) {
            val encrypted = MysqlAuthHandler.encryptPasswordWithRsaPublicKey(password, scramble, asText)
            sendPacket(encrypted, nextSeq)
            return
        }
        throw MysqlException("Unsupported MySQL AuthMoreData payload for plugin '$plugin'")
    }

    private suspend fun sendFullAuthCredentials(
        plugin: String,
        scramble: ByteArray,
        password: String,
        nextSeq: Int
    ) {
        if (isTlsActive) {
            sendPacket((password + "\u0000").encodeToByteArray(), nextSeq)
            return
        }
        val presetPem = options.serverRsaPublicKeyPem
        if (presetPem != null) {
            val encrypted = MysqlAuthHandler.encryptPasswordWithRsaPublicKey(password, scramble, presetPem)
            sendPacket(encrypted, nextSeq)
            return
        }
        if (!options.allowPublicKeyRetrieval) {
            throw MysqlException(
                "MySQL '$plugin' full authentication requires TLS, serverRsaPublicKeyPem, or allowPublicKeyRetrieval=true"
            )
        }
        val reqByte = if (plugin == "sha256_password") 0x01.toByte() else 0x02.toByte()
        sendPacket(byteArrayOf(reqByte), nextSeq)
        val pubKeyPkt = readPacketAwait(options.connectTimeoutMs)
        val header = pubKeyPkt.headerByte(0)
        if (header == 0xFF) {
            throw errToException(MysqlWireCodec.parseErrPacket(pubKeyPkt.payload, negotiatedCapsFlags))
        }
        val rawPem = if (header == 0x01) {
            MysqlWireCodec.parseAuthMoreData(pubKeyPkt.payload).data
        } else {
            pubKeyPkt.payload
        }
        val pem = rawPem.decodeToString().trimEnd('\u0000')
        val encrypted = MysqlAuthHandler.encryptPasswordWithRsaPublicKey(password, scramble, pem)
        sendPacket(encrypted, (pubKeyPkt.sequenceId + 1) and 0xFF)
    }

    private suspend fun readAllResultSets(
        binaryMode: Boolean,
        stream: MysqlStreamingQuery?
    ): MysqlResultSet {
        val results = mutableListOf<MysqlResultSet>()
        while (true) {
            val single = readSingleResultSet(binaryMode, stream)
            results.add(single)
            stream?.dispatchResult(single)
            if ((single.serverStatus and MysqlCapabilities.SERVER_MORE_RESULTS_EXISTS) == 0) {
                break
            }
        }
        val first = results.first()
        return if (results.size == 1) {
            first
        } else {
            first.copy(moreResults = results.drop(1))
        }
    }

    private suspend fun readSingleResultSet(
        binaryMode: Boolean,
        stream: MysqlStreamingQuery?
    ): MysqlResultSet {
        val head = readPacketAwait(options.queryTimeoutMs)
        return when (head.headerByte(0)) {
            0x00 -> {
                val ok = MysqlWireCodec.parseOkPacket(head.payload, negotiatedCapsFlags)
                updateStatusFromOk(ok)
                MysqlResultSet(
                    affectedRows = ok.affectedRows,
                    lastInsertId = ok.lastInsertId,
                    serverStatus = ok.statusFlags,
                    warningCount = ok.warnings,
                    info = ok.info
                )
            }
            0xFF -> {
                throw errToException(MysqlWireCodec.parseErrPacket(head.payload, negotiatedCapsFlags))
            }
            0xFB -> {
                throw MysqlException("LOCAL INFILE requests are disabled in knode-mysql client")
            }
            else -> {
                val (colCountLong, _) = MysqlWireCodec.readLenEncInt(head.payload, 0)
                val colCount = colCountLong.toInt()
                val columns = ArrayList<MysqlColumnDefinition>(colCount)
                for (i in 0 until colCount) {
                    val colPkt = readPacketAwait(options.queryTimeoutMs)
                    if (colPkt.headerByte(0) == 0xFF) {
                        throw errToException(MysqlWireCodec.parseErrPacket(colPkt.payload, negotiatedCapsFlags))
                    }
                    columns.add(MysqlWireCodec.parseColumnDefinition41(colPkt.payload))
                }
                val deprecateEof = MysqlCapabilities.hasFlag(negotiatedCapsFlags, MysqlCapabilities.CLIENT_DEPRECATE_EOF)
                if (!deprecateEof) {
                    val eofPkt = readPacketAwait(options.queryTimeoutMs)
                    if (eofPkt.headerByte(0) == 0xFE) {
                        val eof = MysqlWireCodec.parseEofPacket(eofPkt.payload, negotiatedCapsFlags)
                        lock.withLock { serverStatusFlags = eof.statusFlags }
                    } else if (eofPkt.headerByte(0) == 0xFF) {
                        throw errToException(MysqlWireCodec.parseErrPacket(eofPkt.payload, negotiatedCapsFlags))
                    }
                }
                stream?.dispatchColumns(columns)

                val bufferedRows = if (stream == null) mutableListOf<MysqlRow>() else null
                var finalStatus = lock.withLock { serverStatusFlags }
                var warnings = 0
                while (true) {
                    val pkt = readPacketAwait(options.queryTimeoutMs)
                    val firstByte = pkt.headerByte(0)
                    if (firstByte == 0xFF) {
                        throw errToException(MysqlWireCodec.parseErrPacket(pkt.payload, negotiatedCapsFlags))
                    }
                    if (firstByte == 0xFE && pkt.payload.size < MysqlWireCodec.MAX_PACKET_PAYLOAD) {
                        if (deprecateEof) {
                            val ok = MysqlWireCodec.parseOkPacket(pkt.payload, negotiatedCapsFlags)
                            updateStatusFromOk(ok)
                            finalStatus = ok.statusFlags
                            warnings = ok.warnings
                        } else {
                            val eof = MysqlWireCodec.parseEofPacket(pkt.payload, negotiatedCapsFlags)
                            lock.withLock { serverStatusFlags = eof.statusFlags }
                            finalStatus = eof.statusFlags
                            warnings = eof.warnings
                        }
                        break
                    }
                    val row = if (binaryMode) {
                        MysqlWireCodec.parseBinaryResultSetRow(pkt.payload, columns)
                    } else {
                        MysqlWireCodec.parseTextResultSetRow(pkt.payload, columns)
                    }
                    if (stream != null) {
                        stream.dispatchRow(row)
                    } else {
                        bufferedRows?.add(row)
                    }
                }
                MysqlResultSet(
                    columns = columns,
                    rows = bufferedRows ?: emptyList(),
                    serverStatus = finalStatus,
                    warningCount = warnings
                )
            }
        }
    }

    private fun <T> enqueueCommand(label: String, block: suspend () -> T): KNodePromise<T> {
        val resolvers = KNodePromise.withResolvers<T>(eventLoop)
        val waiter = CommandWaiter {
            connScope.launch {
                try {
                    val res = block()
                    resolvers.resolve(res)
                } catch (err: Throwable) {
                    resolvers.reject(err)
                } finally {
                    finishCommandSlot()
                }
            }
        }
        val runNow = lock.withLock {
            if (!commandRunning) {
                commandRunning = true
                true
            } else {
                commandQueue.addLast(waiter)
                false
            }
        }
        if (runNow) waiter.op()
        return resolvers.promise
    }

    private fun finishCommandSlot() {
        val next = lock.withLock {
            if (commandQueue.isNotEmpty()) {
                commandQueue.removeFirst()
            } else {
                commandRunning = false
                null
            }
        }
        next?.op?.invoke()
    }

    private suspend fun connectTcpAwait(): KNodeDuplex {
        val resolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
        val sock = netModule().connect(
            KNodeNetConnectOptions(
                port = options.port,
                host = options.host,
                timeoutMs = options.connectTimeoutMs,
                noDelay = true
            )
        )
        var settled = false
        lateinit var dConn: KNodeDisposable
        lateinit var dErr: KNodeDisposable
        dConn = sock.onConnect {
            dConn.dispose(); dErr.dispose()
            if (!settled) { settled = true; resolvers.resolve(sock) }
        }
        dErr = sock.onError { err ->
            dConn.dispose(); dErr.dispose()
            if (!settled) { settled = true; resolvers.reject(err) }
        }
        return resolvers.promise.await()
    }

    private fun attachTransport(sock: KNodeDuplex) {
        detachTransport()
        lock.withLock {
            transport = sock
            connectedFlag = true
            closeEmitted = false
        }
        val d1 = sock.onData { buf -> onWireBytes(buf.toByteArray()) }
        val d2 = sock.onError { err ->
            failPacketWaiter(err)
            emit("error", err)
        }
        val d3 = sock.onEnd {
            lock.withLock {
                connectedFlag = false
                authenticatedFlag = false
            }
            failPacketWaiter(MysqlException("MySQL server closed the connection"))
        }
        val d4 = sock.onClose {
            lock.withLock {
                connectedFlag = false
                authenticatedFlag = false
            }
            failPacketWaiter(MysqlException("MySQL connection closed"))
            emitCloseOnce()
        }
        lock.withLock { disposables.addAll(listOf(d1, d2, d3, d4)) }
    }

    private fun detachTransport() {
        val list = lock.withLock {
            val copy = disposables.toList()
            disposables.clear()
            copy
        }
        for (d in list) d.dispose()
    }

    private fun onWireBytes(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        if (lock.withLock { pausedWireForTls }) {
            lock.withLock {
                tlsLeftover = tlsLeftover + bytes
            }
            return
        }
        val assembled = mutableListOf<MysqlWirePacket>()
        try {
            lock.withLock {
                val comp = compressedAssembler
                if (compressionActiveFlag && comp != null) {
                    comp.feed(bytes)
                    while (true) {
                        val p = comp.nextPacket() ?: break
                        assembled.add(p)
                    }
                } else {
                    frameAssembler.feed(bytes)
                    while (true) {
                        val p = frameAssembler.nextPacket() ?: break
                        assembled.add(p)
                    }
                }
            }
        } catch (err: Throwable) {
            failPacketWaiter(err)
            emit("error", err)
            return
        }
        for (pkt in assembled) {
            deliverPacket(pkt)
        }
    }

    private fun isBenignPeerCloseError(err: Throwable): Boolean {
        val msg = err.message.orEmpty()
        return msg.contains("closed", ignoreCase = true) ||
            msg.contains("ECONNRESET", ignoreCase = true) ||
            msg.contains("EPIPE", ignoreCase = true) ||
            msg.contains("EOF", ignoreCase = true)
    }

    private fun deliverPacket(pkt: MysqlWirePacket) {
        val waiter = lock.withLock {
            val w = packetWaiter
            if (w != null) {
                packetWaiter = null
                w
            } else {
                incomingPackets.addLast(pkt)
                null
            }
        }
        waiter?.resolve(pkt)
    }

    private suspend fun readPacketAwait(timeoutMs: Long): MysqlWirePacket {
        val immediate = lock.withLock {
            if (incomingPackets.isNotEmpty()) incomingPackets.removeFirst() else null
        }
        if (immediate != null) return immediate
        if (!isConnected) throw MysqlException("MySQL connection is closed")

        val resolvers = KNodePromise.withResolvers<MysqlWirePacket>(eventLoop)
        var timer: KNodeTimerHandle? = null
        if (timeoutMs > 0L) {
            timer = eventLoop.setTimeout(timeoutMs) {
                val removed = lock.withLock {
                    if (packetWaiter === resolvers) {
                        packetWaiter = null
                        true
                    } else {
                        false
                    }
                }
                if (removed) {
                    resolvers.reject(MysqlException("Timed out waiting for MySQL response packet (${timeoutMs}ms)"))
                }
            }
            timer.unref()
        }
        val lateImmediate = lock.withLock {
            if (incomingPackets.isNotEmpty()) {
                incomingPackets.removeFirst()
            } else {
                packetWaiter = resolvers
                null
            }
        }
        if (lateImmediate != null) {
            timer?.cancel()
            return lateImmediate
        }
        return try {
            resolvers.promise.await()
        } finally {
            timer?.cancel()
        }
    }

    private fun sendPacket(payload: ByteArray, startSequenceId: Int) {
        val sock = lock.withLock { transport }
            ?: throw MysqlException("Cannot write MySQL packet: connection is not open")
        val (framed, _) = MysqlWireCodec.framePayload(payload, startSequenceId)
        if (isCompressionActive) {
            val (compBytes, nextCompSeq) = MysqlWireCodec.frameCompressedPayload(framed, compressedSeq)
            compressedSeq = nextCompSeq
            sock.write(KNodeBuffer.wrap(compBytes))
        } else {
            sock.write(KNodeBuffer.wrap(framed))
        }
    }

    private fun failPacketWaiter(err: Throwable) {
        val w = lock.withLock {
            val cur = packetWaiter
            packetWaiter = null
            cur
        }
        w?.reject(err)
    }

    private fun combineLeftoverBytes(): ByteArray = lock.withLock {
        val rem = frameAssembler.drainUnconsumed()
        val combined = if (tlsLeftover.isEmpty()) rem else rem + tlsLeftover
        tlsLeftover = ByteArray(0)
        combined
    }

    private fun updateStatusFromOk(ok: MysqlWireCodec.OkPacket) {
        lock.withLock { serverStatusFlags = ok.statusFlags }
    }

    private fun errToException(err: MysqlWireCodec.ErrPacket): MysqlException =
        MysqlException(err.message, err.errorCode, err.sqlState.ifEmpty { null })

    private fun noBackslashEscapes(): Boolean =
        MysqlCapabilities.hasFlag(lock.withLock { serverStatusFlags }, MysqlCapabilities.SERVER_STATUS_NO_BACKSLASH_ESCAPES)

    private fun escapeStringLiteral(str: String): String {
        val sb = StringBuilder(str.length + 4)
        sb.append('\'')
        val noBs = noBackslashEscapes()
        for (ch in str) {
            if (noBs) {
                if (ch == '\'') sb.append("''") else sb.append(ch)
            } else {
                when (ch) {
                    '\u0000' -> sb.append("\\0")
                    '\b' -> sb.append("\\b")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    '\u001A' -> sb.append("\\Z")
                    '\'' -> sb.append("\\'")
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    else -> sb.append(ch)
                }
            }
        }
        sb.append('\'')
        return sb.toString()
    }

    private fun formatHexLiteral(bytes: ByteArray): String {
        val hex = KNodeBuffer.wrap(bytes).toString(KNodeBufferEncoding.HEX)
        return "X'$hex'"
    }

    private fun buildTlsConnectOptions(opts: MysqlConnectOptions) = when (opts.security) {
        MysqlSecurityMode.VERIFY_IDENTITY -> opts.tlsOptions.copy(
            port = opts.port,
            host = opts.host,
            servername = opts.tlsOptions.servername ?: opts.host,
            rejectUnauthorized = true
        )
        MysqlSecurityMode.VERIFY_CA -> opts.tlsOptions.copy(
            port = opts.port,
            host = opts.host,
            servername = "",
            rejectUnauthorized = true
        )
        MysqlSecurityMode.REQUIRED -> opts.tlsOptions.copy(
            port = opts.port,
            host = opts.host,
            servername = opts.tlsOptions.servername ?: opts.host,
            rejectUnauthorized = opts.tlsOptions.rejectUnauthorized && opts.tlsOptions.ca.isNotEmpty()
        )
        else -> opts.tlsOptions.copy(
            port = opts.port,
            host = opts.host,
            servername = opts.tlsOptions.servername ?: opts.host,
            rejectUnauthorized = false
        )
    }

    private fun closeInternal(destroy: Boolean) {
        detachTransport()
        val sock = lock.withLock {
            connectedFlag = false
            authenticatedFlag = false
            val s = transport
            transport = null
            s
        }
        failPacketWaiter(MysqlException("MySQL connection closed"))
        if (destroy) sock?.dispose() else sock?.close()
        emitCloseOnce()
        connScope.cancel()
    }

    private fun emitCloseOnce() {
        val shouldEmit = lock.withLock {
            if (closeEmitted) false else {
                closeEmitted = true
                true
            }
        }
        if (shouldEmit) {
            emit("close")
        }
    }
}
