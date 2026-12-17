package com.nexustools.knode.ftp.client

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.ftp.common.FtpCommand
import com.nexustools.knode.ftp.common.FtpControlCodec
import com.nexustools.knode.ftp.common.FtpException
import com.nexustools.knode.ftp.common.FtpFileEntry
import com.nexustools.knode.ftp.common.FtpListParser
import com.nexustools.knode.ftp.common.FtpProtectionLevel
import com.nexustools.knode.ftp.common.FtpReply
import com.nexustools.knode.ftp.common.FtpReplyCode
import com.nexustools.knode.ftp.common.FtpSecurityMode
import com.nexustools.knode.ftp.common.FtpTransferMode
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.modules.stream.Writable
import com.nexustools.knode.modules.tls.KNodeTlsUpgrade
import com.nexustools.knode.modules.tls.KNodeTls
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Promise- and coroutine-first async FTP/FTPS client built on `knode` `net` and `tls` sockets.
 * Supports RFC 959, RFC 2228/4217 (`AUTH TLS` -> `PBSZ 0` -> `PROT P` and Implicit FTPS),
 * RFC 2428 (`EPSV`/`EPRT`), and RFC 3659 (`MLSD`/`MLST`/`SIZE`/`MDTM`/`REST` resume).
 */
open class FtpClient(
    val options: FtpClientOptions = FtpClientOptions(),
    val eventLoop: KNodeEventLoop = KNodeEventLoop.current()
) : KNodeEventEmitter() {
    private val lock = KNodePlatformLock()
    private val codec = FtpControlCodec()
    private val dataChannelClient = FtpDataChannelClient(options, eventLoop)

    private var controlSocket: KNodeDuplex? = null
    private var transportDisposables = mutableListOf<KNodeDisposable>()
    private val pendingReplyWaiters = ArrayDeque<KNodePromiseResolvers<FtpReply>>()
    private val readyReplies = ArrayDeque<FtpReply>()
    private val commandLockQueue = ArrayDeque<() -> KNodePromise<Unit>>()
    private var commandBusy = false

    private var connectedFlag = false
    private var closeEmittedFlag = false
    private var tlsActiveFlag = false
    private var protectionLevelValue = FtpProtectionLevel.CLEAR
    private var serverFeatures = setOf<String>()
    private var currentTransferMode = options.transferMode

    val isConnected: Boolean
        get() = lock.withLock { connectedFlag }

    val isTlsActive: Boolean
        get() = lock.withLock { tlsActiveFlag }

    val protectionLevel: FtpProtectionLevel
        get() = lock.withLock { protectionLevelValue }

    val isDataProtected: Boolean
        get() = lock.withLock { protectionLevelValue == FtpProtectionLevel.PRIVATE }

    val features: Set<String>
        get() = lock.withLock { serverFeatures }

    private fun netModule(): KNodeNetModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.NET) as? KNodeNetModule) ?: KNodeNet

    private fun tlsModule(): KNodeTlsModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.TLS) as? KNodeTlsModule) ?: KNodeTls

    fun connect(): KNodePromise<FtpReply> {
        val openPromise: KNodePromise<KNodeDuplex> = if (options.security == FtpSecurityMode.IMPLICIT_TLS) {
            connectImplicitTls()
        } else {
            connectPlainTcp()
        }

        return openPromise.thenCompose { sock ->
            attachControlTransport(sock)
            if (options.security == FtpSecurityMode.IMPLICIT_TLS) {
                lock.withLock {
                    tlsActiveFlag = true
                }
            }
            awaitNextReply("CONNECT").thenCompose { greeting ->
                if (!greeting.isPositive) {
                    throw FtpException(
                        message = "FTP server rejected connection: ${greeting.code} ${greeting.message}",
                        replyCode = greeting.code,
                        reply = greeting
                    )
                }
                if (options.security == FtpSecurityMode.EXPLICIT_TLS ||
                    options.security == FtpSecurityMode.EXPLICIT_TLS_REQUIRED
                ) {
                    upgradeControlViaAuthTls(greeting)
                } else {
                    KNodePromise.resolve(greeting, eventLoop)
                }
            }.thenCompose { greeting ->
                if (options.security == FtpSecurityMode.IMPLICIT_TLS) {
                    sendCommandInternal(FtpCommand.PBSZ, "0").thenCompose { pbsz ->
                        if (pbsz.isPositive) {
                            sendCommandInternal(FtpCommand.PROT, "P").then { prot ->
                                if (prot.isPositive) {
                                    lock.withLock { protectionLevelValue = FtpProtectionLevel.PRIVATE }
                                }
                                greeting
                            }
                        } else {
                            KNodePromise.resolve(greeting, eventLoop)
                        }
                    }
                } else {
                    KNodePromise.resolve(greeting, eventLoop)
                }
            }.thenCompose { greeting ->
                login(options.username, options.password).then { greeting }
            }
        }
    }

    suspend fun connectAwait(): FtpReply = connect().await()

    fun login(
        username: String = options.username,
        password: String = options.password,
        account: String? = null
    ): KNodePromise<FtpReply> = enqueueSerialized {
        sendCommandInternal(FtpCommand.USER, username).thenCompose { userReply ->
            when {
                userReply.code == 230 -> KNodePromise.resolve(userReply, eventLoop)
                userReply.code == 331 -> sendCommandInternal(FtpCommand.PASS, password).thenCompose { passReply ->
                    if (passReply.code == 332 && account != null) {
                        sendCommandInternal(FtpCommand.ACCT, account)
                    } else {
                        KNodePromise.resolve(passReply, eventLoop)
                    }
                }
                else -> throw FtpException(
                    message = "USER rejected: ${userReply.code} ${userReply.message}",
                    replyCode = userReply.code,
                    reply = userReply,
                    command = FtpCommand.USER
                )
            }
        }.thenCompose { authReply ->
            if (!authReply.isPositive) {
                throw FtpException(
                    message = "FTP login failed: ${authReply.code} ${authReply.message}",
                    replyCode = authReply.code,
                    reply = authReply,
                    command = FtpCommand.PASS
                )
            }
            queryFeatAndSetup().then { authReply }
        }
    }

    suspend fun loginAwait(
        username: String = options.username,
        password: String = options.password,
        account: String? = null
    ): FtpReply = login(username, password, account).await()

    fun pwd(): KNodePromise<String> = rawCommand(FtpCommand.PWD).then { reply ->
        ensurePositive(reply, FtpCommand.PWD)
        extractQuotedPath(reply.message) ?: reply.message.trim()
    }

    suspend fun pwdAwait(): String = pwd().await()

    fun cd(path: String): KNodePromise<String> = rawCommand(FtpCommand.CWD, path).thenCompose { reply ->
        ensurePositive(reply, FtpCommand.CWD)
        pwd()
    }

    suspend fun cdAwait(path: String): String = cd(path).await()

    fun cdup(): KNodePromise<String> = rawCommand(FtpCommand.CDUP).thenCompose { reply ->
        ensurePositive(reply, FtpCommand.CDUP)
        pwd()
    }

    suspend fun cdupAwait(): String = cdup().await()

    fun setTransferMode(mode: FtpTransferMode): KNodePromise<Unit> =
        rawCommand(FtpCommand.TYPE, mode.typeCode).then { reply ->
            ensurePositive(reply, FtpCommand.TYPE)
            lock.withLock { currentTransferMode = mode }
        }

    suspend fun setTransferModeAwait(mode: FtpTransferMode): Unit = setTransferMode(mode).await()

    fun list(path: String? = null): KNodePromise<List<FtpFileEntry>> =
        executeTextDataCommand(FtpCommand.LIST, path).then { listing ->
            FtpListParser.parseList(listing)
        }

    suspend fun listAwait(path: String? = null): List<FtpFileEntry> = list(path).await()

    fun nlst(path: String? = null): KNodePromise<List<String>> =
        executeTextDataCommand(FtpCommand.NLST, path).then { listing ->
            listing.lineSequence()
                .map { it.trimEnd('\r') }
                .filter { it.isNotEmpty() }
                .toList()
        }

    suspend fun nlstAwait(path: String? = null): List<String> = nlst(path).await()

    fun mlsd(path: String? = null): KNodePromise<List<FtpFileEntry>> =
        executeTextDataCommand(FtpCommand.MLSD, path).then { listing ->
            FtpListParser.parseMlsd(listing)
        }

    suspend fun mlsdAwait(path: String? = null): List<FtpFileEntry> = mlsd(path).await()

    fun mlst(path: String? = null): KNodePromise<FtpFileEntry?> =
        rawCommand(FtpCommand.MLST, path).then { reply ->
            ensurePositive(reply, FtpCommand.MLST)
            FtpListParser.parseMlst(reply)
        }

    suspend fun mlstAwait(path: String? = null): FtpFileEntry? = mlst(path).await()

    fun size(remotePath: String): KNodePromise<Long> =
        rawCommand(FtpCommand.SIZE, remotePath).then { reply ->
            ensurePositive(reply, FtpCommand.SIZE)
            reply.message.trim().toLongOrNull()
                ?: throw FtpException("Invalid SIZE response: '${reply.message}'", reply.code, reply, FtpCommand.SIZE)
        }

    suspend fun sizeAwait(remotePath: String): Long = size(remotePath).await()

    fun lastModified(remotePath: String): KNodePromise<Long> =
        rawCommand(FtpCommand.MDTM, remotePath).then { reply ->
            ensurePositive(reply, FtpCommand.MDTM)
            FtpListParser.parseMdtmTimestamp(reply.message.trim())
                ?: throw FtpException("Invalid MDTM response: '${reply.message}'", reply.code, reply, FtpCommand.MDTM)
        }

    suspend fun lastModifiedAwait(remotePath: String): Long = lastModified(remotePath).await()

    fun mkdir(path: String): KNodePromise<String> =
        rawCommand(FtpCommand.MKD, path).then { reply ->
            ensurePositive(reply, FtpCommand.MKD)
            extractQuotedPath(reply.message) ?: path
        }

    suspend fun mkdirAwait(path: String): String = mkdir(path).await()

    fun rmdir(path: String): KNodePromise<Unit> =
        rawCommand(FtpCommand.RMD, path).then { reply ->
            ensurePositive(reply, FtpCommand.RMD)
        }

    suspend fun rmdirAwait(path: String): Unit = rmdir(path).await()

    fun delete(path: String): KNodePromise<Unit> =
        rawCommand(FtpCommand.DELE, path).then { reply ->
            ensurePositive(reply, FtpCommand.DELE)
        }

    suspend fun deleteAwait(path: String): Unit = delete(path).await()

    fun rename(fromPath: String, toPath: String): KNodePromise<Unit> = enqueueSerialized {
        sendCommandInternal(FtpCommand.RNFR, fromPath).thenCompose { r1 ->
            if (!r1.isPositiveIntermediate && !r1.isPositive) {
                throw FtpException("RNFR failed: ${r1.code} ${r1.message}", r1.code, r1, FtpCommand.RNFR)
            }
            sendCommandInternal(FtpCommand.RNTO, toPath).then { r2 ->
                ensurePositive(r2, FtpCommand.RNTO)
            }
        }
    }

    suspend fun renameAwait(fromPath: String, toPath: String): Unit = rename(fromPath, toPath).await()

    fun downloadStream(remotePath: String, startOffset: Long = 0L): KNodePromise<KNodeReadable> {
        val stream = Readable(KNodeStreamOptions(autoDestroy = false))
        val readyResolvers = KNodePromise.withResolvers<KNodeReadable>(eventLoop)
        var readyResolved = false

        enqueueSerialized {
            prepareTransferWithOffset(startOffset).thenCompose {
                openDataChannel(bufferInbound = true)
            }.thenCompose { channel ->
                sendCommandInternal(FtpCommand.RETR, remotePath).thenCompose { preReply ->
                    if (!preReply.isPreliminary && !preReply.isPositive) {
                        channel.cancel()
                        throw FtpException(
                            "RETR failed: ${preReply.code} ${preReply.message}",
                            preReply.code,
                            preReply,
                            FtpCommand.RETR
                        )
                    }
                    readyResolved = true
                    readyResolvers.resolve(stream)
                    val completionPromise = awaitNextReply(FtpCommand.RETR)
                    channel.awaitSocket().thenCompose { dataSock ->
                        val dataDone = KNodePromise.withResolvers<Unit>(eventLoop)
                        consumeInboundDataChannel(
                            channel = channel,
                            dataSock = dataSock,
                            onChunk = { chunk -> stream.push(chunk) },
                            onDone = { dataDone.resolve(Unit) },
                            onFail = { err -> dataDone.reject(err) }
                        )
                        KNodePromise.all(listOf<KNodePromise<Any?>>(dataDone.promise, completionPromise)).then { results ->
                            val finalReply = results[1] as FtpReply
                            ensurePositive(finalReply, FtpCommand.RETR)
                            stream.push(null)
                        }.catchError { err ->
                            stream.destroy(err)
                            throw err
                        }
                    }
                }
            }
        }.catchError { err ->
            if (!readyResolved) {
                readyResolvers.reject(err)
            } else {
                stream.destroy(err)
            }
            false
        }

        return readyResolvers.promise
    }

    suspend fun downloadStreamAwait(remotePath: String, startOffset: Long = 0L): KNodeReadable =
        downloadStream(remotePath, startOffset).await()

    fun downloadTo(
        remotePath: String,
        writable: KNodeWritable,
        resumeOffset: Long = 0L,
        onProgress: ((FtpTransferProgress) -> Unit)? = null
    ): KNodePromise<Long> = enqueueSerialized {
        prepareTransferWithOffset(resumeOffset).thenCompose {
            openDataChannel(bufferInbound = true)
        }.thenCompose { channel ->
            sendCommandInternal(FtpCommand.RETR, remotePath).thenCompose { preReply ->
                if (!preReply.isPreliminary && !preReply.isPositive) {
                    channel.cancel()
                    throw FtpException(
                        "RETR failed: ${preReply.code} ${preReply.message}",
                        preReply.code,
                        preReply,
                        FtpCommand.RETR
                    )
                }
                val startNanos = eventLoop.hook.monotonicNanos()
                val completionPromise = awaitNextReply(FtpCommand.RETR)
                channel.awaitSocket().thenCompose { dataSock ->
                    val dataDone = KNodePromise.withResolvers<Long>(eventLoop)
                    var total = 0L
                    consumeInboundDataChannel(
                        channel = channel,
                        dataSock = dataSock,
                        onChunk = { chunk ->
                            total += chunk.length
                            writable.write(chunk)
                            if (onProgress != null) {
                                val elapsedSec = ((eventLoop.hook.monotonicNanos() - startNanos).coerceAtLeast(1L)) / 1_000_000_000.0
                                val snap = FtpTransferProgress(total, null, total.toDouble() / elapsedSec, resumeOffset)
                                onProgress(snap)
                                emit("progress", snap)
                            }
                        },
                        onDone = {
                            writable.end().then {
                                dataDone.resolve(total)
                            }.catchError { err ->
                                dataDone.reject(err)
                            }
                        },
                        onFail = { err -> dataDone.reject(err) }
                    )
                    KNodePromise.all(listOf<KNodePromise<Any?>>(dataDone.promise, completionPromise)).then { results ->
                        val transferred = results[0] as Long
                        val finalReply = results[1] as FtpReply
                        ensurePositive(finalReply, FtpCommand.RETR)
                        transferred
                    }
                }
            }
        }
    }

    suspend fun downloadToAwait(
        remotePath: String,
        writable: KNodeWritable,
        resumeOffset: Long = 0L,
        onProgress: ((FtpTransferProgress) -> Unit)? = null
    ): Long = downloadTo(remotePath, writable, resumeOffset, onProgress).await()

    fun downloadBytes(
        remotePath: String,
        startOffset: Long = 0L,
        onProgress: ((FtpTransferProgress) -> Unit)? = null
    ): KNodePromise<KNodeBuffer> {
        val chunks = mutableListOf<KNodeBuffer>()
        val sink = object : Writable(KNodeStreamOptions(autoDestroy = false)) {
            override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
                if (chunk.length > 0) chunks.add(chunk)
                return KNodePromise.resolve(Unit, eventLoop)
            }
        }
        return downloadTo(remotePath, sink, startOffset, onProgress).then {
            if (chunks.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(chunks)
        }
    }

    suspend fun downloadBytesAwait(
        remotePath: String,
        startOffset: Long = 0L,
        onProgress: ((FtpTransferProgress) -> Unit)? = null
    ): KNodeBuffer = downloadBytes(remotePath, startOffset, onProgress).await()

    fun uploadStream(
        remotePath: String,
        append: Boolean = false,
        startOffset: Long = 0L
    ): KNodePromise<KNodeWritable> {
        val readyResolvers = KNodePromise.withResolvers<KNodeWritable>(eventLoop)
        var readyResolved = false
        val verb = if (append) FtpCommand.APPE else FtpCommand.STOR
        enqueueSerialized {
            prepareTransferWithOffset(if (append) 0L else startOffset).thenCompose {
                openDataChannel()
            }.thenCompose { channel ->
                sendCommandInternal(verb, remotePath).thenCompose { preReply ->
                    if (!preReply.isPreliminary && !preReply.isPositive) {
                        channel.cancel()
                        throw FtpException(
                            "$verb failed: ${preReply.code} ${preReply.message}",
                            preReply.code,
                            preReply,
                            verb
                        )
                    }
                    val completionPromise = awaitNextReply(verb)
                    channel.awaitSocket().thenCompose { dataSock ->
                        val transferFinish = KNodePromise.withResolvers<Unit>(eventLoop)
                        val writable = object : Writable(KNodeStreamOptions(autoDestroy = false)) {
                            override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
                                dataSock.write(chunk)
                                return dataSock.flush()
                            }

                            override fun finalWrite(): KNodePromise<Unit> =
                                dataSock.end().thenCompose {
                                    completionPromise
                                }.then { finalReply ->
                                    dataSock.dispose()
                                    ensurePositive(finalReply, verb)
                                    transferFinish.resolve(Unit)
                                }.catchError { err ->
                                    dataSock.dispose()
                                    transferFinish.reject(err)
                                    throw err
                                }
                        }
                        readyResolved = true
                        readyResolvers.resolve(writable)
                        transferFinish.promise
                    }
                }
            }
        }.catchError { err ->
            if (!readyResolved) {
                readyResolvers.reject(err)
            }
        }
        return readyResolvers.promise
    }

    suspend fun uploadStreamAwait(
        remotePath: String,
        append: Boolean = false,
        startOffset: Long = 0L
    ): KNodeWritable = uploadStream(remotePath, append, startOffset).await()

    fun uploadFrom(
        readable: KNodeReadable,
        remotePath: String,
        append: Boolean = false,
        resumeOffset: Long = 0L,
        onProgress: ((FtpTransferProgress) -> Unit)? = null
    ): KNodePromise<Long> = enqueueSerialized {
        val verb = if (append) FtpCommand.APPE else FtpCommand.STOR
        prepareTransferWithOffset(if (append) 0L else resumeOffset).thenCompose {
            openDataChannel()
        }.thenCompose { channel ->
            sendCommandInternal(verb, remotePath).thenCompose { preReply ->
                if (!preReply.isPreliminary && !preReply.isPositive) {
                    channel.cancel()
                    throw FtpException(
                        "$verb failed: ${preReply.code} ${preReply.message}",
                        preReply.code,
                        preReply,
                        verb
                    )
                }
                val startNanos = eventLoop.hook.monotonicNanos()
                val completionPromise = awaitNextReply(verb)
                channel.awaitSocket().thenCompose { dataSock ->
                    var transferred = 0L
                    val countingStream = object : Writable(KNodeStreamOptions(autoDestroy = false)) {
                        override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
                            transferred += chunk.length
                            dataSock.write(chunk)
                            if (onProgress != null) {
                                val elapsedSec = ((eventLoop.hook.monotonicNanos() - startNanos).coerceAtLeast(1L)) / 1_000_000_000.0
                                val snap = FtpTransferProgress(transferred, null, transferred.toDouble() / elapsedSec, resumeOffset)
                                onProgress(snap)
                                this@FtpClient.emit("progress", snap)
                            }
                            return dataSock.flush()
                        }

                        override fun finalWrite(): KNodePromise<Unit> = dataSock.end()
                    }
                    readable.pipe(countingStream, endDestination = true).thenCompose {
                        completionPromise
                    }.then { finalReply ->
                        dataSock.dispose()
                        ensurePositive(finalReply, verb)
                        transferred
                    }
                }
            }
        }
    }

    suspend fun uploadFromAwait(
        readable: KNodeReadable,
        remotePath: String,
        append: Boolean = false,
        resumeOffset: Long = 0L,
        onProgress: ((FtpTransferProgress) -> Unit)? = null
    ): Long = uploadFrom(readable, remotePath, append, resumeOffset, onProgress).await()

    fun uploadBytes(
        remotePath: String,
        data: KNodeBuffer,
        append: Boolean = false,
        startOffset: Long = 0L,
        onProgress: ((FtpTransferProgress) -> Unit)? = null
    ): KNodePromise<Long> {
        val src = Readable(KNodeStreamOptions(autoDestroy = false))
        if (data.length > 0) src.push(data)
        src.push(null)
        return uploadFrom(src, remotePath, append, startOffset, onProgress)
    }

    suspend fun uploadBytesAwait(
        remotePath: String,
        data: KNodeBuffer,
        append: Boolean = false,
        startOffset: Long = 0L,
        onProgress: ((FtpTransferProgress) -> Unit)? = null
    ): Long = uploadBytes(remotePath, data, append, startOffset, onProgress).await()

    fun abort(): KNodePromise<FtpReply> {
        val sock = lock.withLock { if (!connectedFlag) null else controlSocket }
            ?: return KNodePromise.reject(FtpException("FTP client is not connected"), eventLoop)
        if (sock.isDisposed) {
            return KNodePromise.reject(FtpException("FTP client is not connected"), eventLoop)
        }
        try {
            sock.write(KNodeBuffer.wrap(FtpControlCodec.encodeAbortSequence()))
        } catch (t: Throwable) {
            return KNodePromise.reject(
                t as? FtpException ?: FtpException("FTP abort failed: ${t.message ?: t}", cause = t),
                eventLoop
            )
        }
        return awaitNextReply(FtpCommand.ABOR).thenCompose { reply ->
            if (reply.code != FtpReplyCode.CONNECTION_CLOSED_TRANSFER_ABORTED.code) {
                KNodePromise.resolve(reply, eventLoop)
            } else {
                drainPairedAbortClosingReply(reply)
            }
        }
    }

    private fun drainPairedAbortClosingReply(abortReply: FtpReply): KNodePromise<FtpReply> {
        val buffered = lock.withLock {
            if (readyReplies.isNotEmpty() && readyReplies.first().code == FtpReplyCode.CLOSING_DATA_CONNECTION.code) {
                readyReplies.removeFirst()
            } else {
                null
            }
        }
        if (buffered != null) return KNodePromise.resolve(abortReply, eventLoop)

        val resolvers = KNodePromise.withResolvers<FtpReply>(eventLoop)
        val out = KNodePromise.withResolvers<FtpReply>(eventLoop)
        val timer = eventLoop.setTimeout(50L) {
            val removed = lock.withLock { pendingReplyWaiters.remove(resolvers) }
            if (removed) {
                out.resolve(abortReply)
            }
        }
        timer.unref()
        resolvers.promise.then {
            timer.cancel()
            out.resolve(abortReply)
        }.catchError {
            timer.cancel()
            out.resolve(abortReply)
        }
        lock.withLock {
            pendingReplyWaiters.addLast(resolvers)
        }
        return out.promise
    }

    suspend fun abortAwait(): FtpReply = abort().await()

    fun noop(): KNodePromise<FtpReply> = rawCommand(FtpCommand.NOOP).then { reply ->
        ensurePositive(reply, FtpCommand.NOOP)
        reply
    }

    suspend fun noopAwait(): FtpReply = noop().await()

    fun rawCommand(verb: String, argument: String? = null): KNodePromise<FtpReply> =
        enqueueSerialized {
            sendCommandInternal(verb, argument)
        }

    suspend fun rawCommandAwait(verb: String, argument: String? = null): FtpReply =
        rawCommand(verb, argument).await()

    fun quit(): KNodePromise<FtpReply> = enqueueSerialized {
        sendCommandInternal(FtpCommand.QUIT).thenCompose { reply ->
            close().then { reply }
        }
    }

    suspend fun quitAwait(): FtpReply = quit().await()

    fun close(): KNodePromise<Unit> {
        val sock = lock.withLock {
            connectedFlag = false
            val s = controlSocket
            controlSocket = null
            s
        }
        detachTransportListeners()
        rejectAllPending(FtpException("FTP connection closed"))
        return (sock?.close() ?: KNodePromise.resolve(Unit, eventLoop)).finallyDo {
            emitCloseOnce()
        }
    }

    suspend fun closeAwait(): Unit = close().await()

    private fun connectPlainTcp(): KNodePromise<KNodeDuplex> {
        val resolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
        val sock: KNodeNetSocket = netModule().connect(
            KNodeNetConnectOptions(
                port = options.port,
                host = options.host,
                timeoutMs = options.connectTimeoutMs,
                noDelay = true
            )
        )
        var settled = false
        var connDisp: KNodeDisposable? = null
        var errDisp: KNodeDisposable? = null
        connDisp = sock.onConnect {
            if (!settled) {
                settled = true
                connDisp?.dispose()
                resolvers.resolve(sock)
            }
        }
        errDisp = sock.onError { err ->
            if (!settled) {
                settled = true
                connDisp?.dispose()
                errDisp?.dispose()
                sock.destroy()
                resolvers.reject(err)
            }
        }
        return resolvers.promise
    }

    private fun connectImplicitTls(): KNodePromise<KNodeDuplex> {
        val resolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
        val tlsSock: KNodeTlsSocket = tlsModule().connect(
            options.tlsOptions.copy(
                port = options.port,
                host = options.host,
                servername = options.tlsOptions.servername ?: options.host,
                timeoutMs = options.connectTimeoutMs
            )
        )
        var settled = false
        var secDisp: KNodeDisposable? = null
        var errDisp: KNodeDisposable? = null
        secDisp = tlsSock.onSecureConnect {
            if (!settled) {
                settled = true
                secDisp?.dispose()
                resolvers.resolve(tlsSock)
            }
        }
        errDisp = tlsSock.onError { err ->
            if (!settled) {
                settled = true
                secDisp?.dispose()
                errDisp?.dispose()
                tlsSock.destroy()
                resolvers.reject(err)
            }
        }
        return resolvers.promise
    }

    private fun upgradeControlViaAuthTls(greeting: FtpReply): KNodePromise<FtpReply> {
        return sendCommandInternal(FtpCommand.AUTH, "TLS").thenCompose { authReply ->
            if (!authReply.isPositive) {
                if (options.security == FtpSecurityMode.EXPLICIT_TLS_REQUIRED) {
                    throw FtpException(
                        "AUTH TLS rejected: ${authReply.code} ${authReply.message}",
                        authReply.code,
                        authReply,
                        FtpCommand.AUTH
                    )
                }
                KNodePromise.resolve(greeting, eventLoop)
            } else {
                val rawSock = lock.withLock { controlSocket }
                    ?: throw FtpException("Control socket missing during AUTH TLS")
                detachTransportListeners()
                val leftover = codec.drainBufferedLeftoverBytes()
                codec.reset()
                KNodeTlsUpgrade.upgradeClient(
                    socket = rawSock,
                    initialBufferedBytes = leftover,
                    tlsOptions = options.tlsOptions.copy(
                        port = options.port,
                        host = options.host,
                        servername = options.tlsOptions.servername ?: options.host
                    ),
                    eventLoop = eventLoop
                ).thenCompose { upgraded ->
                    attachControlTransport(upgraded)
                    lock.withLock { tlsActiveFlag = true }
                    sendCommandInternal(FtpCommand.PBSZ, "0").thenCompose { pbszReply ->
                        ensurePositive(pbszReply, FtpCommand.PBSZ)
                        sendCommandInternal(FtpCommand.PROT, "P")
                    }.then { protReply ->
                        ensurePositive(protReply, FtpCommand.PROT)
                        lock.withLock { protectionLevelValue = FtpProtectionLevel.PRIVATE }
                        greeting
                    }
                }
            }
        }
    }

    private fun queryFeatAndSetup(): KNodePromise<Unit> =
        sendCommandInternal(FtpCommand.FEAT).thenCompose { featReply ->
            if (featReply.isPositive) {
                val parsed = featReply.lines
                    .drop(1)
                    .dropLast(1)
                    .map { it.trim().uppercase() }
                    .filter { it.isNotEmpty() }
                    .toSet()
                lock.withLock { serverFeatures = parsed }
            }
            val utf8Chain = if (options.utf8 && featReply.isPositive &&
                lock.withLock { serverFeatures.any { it.startsWith("UTF8") } }
            ) {
                sendCommandInternal(FtpCommand.OPTS, "UTF8 ON").then { Unit }
            } else {
                KNodePromise.resolve(Unit, eventLoop)
            }
            utf8Chain.thenCompose {
                sendCommandInternal(FtpCommand.TYPE, options.transferMode.typeCode).then { typeReply ->
                    if (typeReply.isPositive) {
                        lock.withLock { currentTransferMode = options.transferMode }
                    }
                    Unit
                }
            }
        }

    private fun prepareTransferWithOffset(startOffset: Long): KNodePromise<Unit> {
        val desired = options.transferMode
        val typeChain = if (lock.withLock { currentTransferMode != desired }) {
            sendCommandInternal(FtpCommand.TYPE, desired.typeCode).then { r ->
                ensurePositive(r, FtpCommand.TYPE)
                lock.withLock { currentTransferMode = desired }
                Unit
            }
        } else {
            KNodePromise.resolve(Unit, eventLoop)
        }
        return if (startOffset > 0L) {
            typeChain.thenCompose {
                sendCommandInternal(FtpCommand.REST, startOffset.toString()).then { restReply ->
                    if (!restReply.isPositiveIntermediate && !restReply.isPositive) {
                        throw FtpException(
                            "REST $startOffset failed: ${restReply.code} ${restReply.message}",
                            restReply.code,
                            restReply,
                            FtpCommand.REST
                        )
                    }
                    Unit
                }
            }
        } else {
            typeChain
        }
    }

    private fun openDataChannel(bufferInbound: Boolean = false): KNodePromise<FtpDataChannelClient.PreparedDataChannel> {
        val sock = lock.withLock { controlSocket }
        val localHost = (sock as? KNodeNetSocket)?.localAddress ?: "127.0.0.1"
        val prot = lock.withLock { protectionLevelValue }
        return dataChannelClient.prepareDataChannel(
            controlHost = options.host,
            localControlHost = localHost,
            protectionLevel = prot,
            sendCommand = ::sendCommandInternal,
            bufferInbound = bufferInbound
        )
    }

    private fun consumeInboundDataChannel(
        channel: FtpDataChannelClient.PreparedDataChannel,
        dataSock: KNodeDuplex,
        onChunk: (KNodeBuffer) -> Unit,
        onDone: () -> Unit,
        onFail: (Throwable) -> Unit
    ) {
        val buffered = channel.awaitInboundBuffer?.invoke()
        if (buffered != null) {
            var finished = false
            fun closeAndDone() {
                if (finished) return
                finished = true
                buffered.dispose()
                onDone()
            }
            fun closeAndFail(err: Throwable) {
                if (finished) return
                finished = true
                buffered.dispose()
                onFail(err)
            }
            buffered.consume(
                onData = { buf -> if (!finished) onChunk(buf) },
                onEnd = { closeAndDone() },
                onError = { err -> closeAndFail(err) }
            )
            return
        }
        var finished = false
        var dDisp: KNodeDisposable? = null
        var eDisp: KNodeDisposable? = null
        var errDisp: KNodeDisposable? = null
        fun cleanup() {
            dDisp?.dispose()
            eDisp?.dispose()
            errDisp?.dispose()
        }
        fun finishOk() {
            if (finished) return
            finished = true
            cleanup()
            dataSock.dispose()
            onDone()
        }
        fun finishErr(err: Throwable) {
            if (finished) return
            finished = true
            cleanup()
            dataSock.dispose()
            onFail(err)
        }
        eDisp = dataSock.onEnd { finishOk() }
        errDisp = dataSock.onError { err -> finishErr(err) }
        dDisp = dataSock.onData { buf -> onChunk(buf) }
        if (dataSock.isEnded && !finished) {
            finishOk()
        }
    }

    private fun executeTextDataCommand(verb: String, arg: String?): KNodePromise<String> =
        enqueueSerialized {
            openDataChannel(bufferInbound = true).thenCompose { channel ->
                sendCommandInternal(verb, arg).thenCompose { preReply ->
                    if (!preReply.isPreliminary && !preReply.isPositive) {
                        channel.cancel()
                        throw FtpException(
                            "$verb failed: ${preReply.code} ${preReply.message}",
                            preReply.code,
                            preReply,
                            verb
                        )
                    }
                    val completionPromise = awaitNextReply(verb)
                    channel.awaitSocket().thenCompose { dataSock ->
                        val dataDone = KNodePromise.withResolvers<String>(eventLoop)
                        val chunks = mutableListOf<KNodeBuffer>()
                        consumeInboundDataChannel(
                            channel = channel,
                            dataSock = dataSock,
                            onChunk = { buf -> if (buf.length > 0) chunks.add(buf) },
                            onDone = {
                                val combined = if (chunks.isEmpty()) "" else KNodeBuffer.concat(chunks).toString(KNodeBufferEncoding.UTF8)
                                dataDone.resolve(combined)
                            },
                            onFail = { err -> dataDone.reject(err) }
                        )
                        KNodePromise.all(listOf<KNodePromise<Any?>>(dataDone.promise, completionPromise)).then { results ->
                            val text = results[0] as String
                            val finalReply = results[1] as FtpReply
                            ensurePositive(finalReply, verb)
                            text
                        }
                    }
                }
            }
        }

    private fun attachControlTransport(sock: KNodeDuplex) {
        detachTransportListeners()
        lock.withLock {
            controlSocket = sock
            connectedFlag = true
            closeEmittedFlag = false
        }
        val d1 = sock.onData { buf ->
            try {
                codec.feed(buf)
                val replies = codec.drainReplies()
                for (reply in replies) {
                    emit("reply", reply)
                    deliverReply(reply)
                }
            } catch (err: Throwable) {
                val ftpErr = err as? FtpException ?: FtpException("FTP control transport error: ${err.message ?: err}", cause = err)
                rejectAllPending(ftpErr)
                if (listenerCount("error") > 0) {
                    emit("error", ftpErr)
                }
            }
        }
        val d2 = sock.onError { err ->
            val ftpErr = err as? FtpException ?: FtpException("FTP control transport error: ${err.message ?: err}", cause = err)
            rejectAllPending(ftpErr)
            if (listenerCount("error") > 0) {
                emit("error", ftpErr)
            }
        }
        val d3 = sock.onEnd {
            lock.withLock {
                connectedFlag = false
                if (controlSocket === sock) controlSocket = null
            }
            rejectAllPending(FtpException("FTP control connection closed by server"))
        }
        val d4 = sock.onClose {
            lock.withLock {
                connectedFlag = false
                if (controlSocket === sock) controlSocket = null
            }
            rejectAllPending(FtpException("FTP control connection closed"))
            emitCloseOnce()
        }
        lock.withLock {
            transportDisposables.addAll(listOf(d1, d2, d3, d4))
        }
    }

    private fun emitCloseOnce() {
        val shouldEmit = lock.withLock {
            if (closeEmittedFlag) false else {
                closeEmittedFlag = true
                true
            }
        }
        if (shouldEmit) {
            emit("close")
        }
    }

    private fun detachTransportListeners() {
        val list = lock.withLock {
            val copy = transportDisposables.toList()
            transportDisposables.clear()
            copy
        }
        for (d in list) d.dispose()
    }

    private fun sendCommandInternal(verb: String, argument: String? = null): KNodePromise<FtpReply> {
        val sock = lock.withLock { if (!connectedFlag) null else controlSocket }
            ?: return KNodePromise.reject(FtpException("FTP client is not connected"), eventLoop)
        if (sock.isDisposed) {
            return KNodePromise.reject(FtpException("FTP client is not connected"), eventLoop)
        }
        val cmd = FtpCommand(verb, argument)
        emit("command", cmd)
        val wire = FtpControlCodec.encodeCommand(cmd)
        try {
            sock.write(KNodeBuffer.wrap(wire))
        } catch (t: Throwable) {
            return KNodePromise.reject(
                t as? FtpException ?: FtpException("FTP send failed for $verb: ${t.message ?: t}", cause = t, command = verb),
                eventLoop
            )
        }
        return awaitNextReply(cmd.canonicalVerb)
    }

    private fun awaitNextReply(commandLabel: String): KNodePromise<FtpReply> {
        val immediate = lock.withLock {
            if (readyReplies.isNotEmpty()) readyReplies.removeFirst() else null
        }
        if (immediate != null) {
            return KNodePromise.resolve(immediate, eventLoop)
        }
        val resolvers = KNodePromise.withResolvers<FtpReply>(eventLoop)
        var timer: KNodeTimerHandle? = null
        if (options.commandTimeoutMs > 0L) {
            timer = eventLoop.setTimeout(options.commandTimeoutMs) {
                val removed = lock.withLock { pendingReplyWaiters.remove(resolvers) }
                if (removed) {
                    resolvers.reject(
                        FtpException("FTP command '$commandLabel' timed out after ${options.commandTimeoutMs} ms", command = commandLabel)
                    )
                }
            }
            timer.unref()
        }
        val wrapped = KNodePromise.withResolvers<FtpReply>(eventLoop)
        resolvers.promise.then { r ->
            timer?.cancel()
            wrapped.resolve(r)
        }.catchError { err ->
            timer?.cancel()
            wrapped.reject(err)
        }
        lock.withLock {
            pendingReplyWaiters.addLast(resolvers)
        }
        return wrapped.promise
    }

    private fun deliverReply(reply: FtpReply) {
        val waiter = lock.withLock {
            if (pendingReplyWaiters.isNotEmpty()) {
                pendingReplyWaiters.removeFirst()
            } else {
                readyReplies.addLast(reply)
                null
            }
        }
        waiter?.resolve(reply)
    }

    private fun rejectAllPending(err: Throwable) {
        val waiters = lock.withLock {
            val copy = pendingReplyWaiters.toList()
            pendingReplyWaiters.clear()
            copy
        }
        for (w in waiters) {
            w.reject(err)
        }
    }

    private fun <T> enqueueSerialized(block: () -> KNodePromise<T>): KNodePromise<T> {
        val resolvers = KNodePromise.withResolvers<T>(eventLoop)
        val runner: () -> KNodePromise<Unit> = {
            try {
                block().then { value ->
                    resolvers.resolve(value)
                }.catchError { err ->
                    resolvers.reject(err)
                }
            } catch (t: Throwable) {
                resolvers.reject(t)
                KNodePromise.resolve(Unit, eventLoop)
            }
        }
        val runImmediately = lock.withLock {
            if (commandBusy) {
                commandLockQueue.addLast(runner)
                false
            } else {
                commandBusy = true
                true
            }
        }
        if (runImmediately) {
            runQueuedCommand(runner)
        }
        return resolvers.promise
    }

    private fun runQueuedCommand(task: () -> KNodePromise<Unit>) {
        task().finallyDo {
            val next = lock.withLock {
                if (commandLockQueue.isNotEmpty()) {
                    commandLockQueue.removeFirst()
                } else {
                    commandBusy = false
                    null
                }
            }
            if (next != null) {
                runQueuedCommand(next)
            }
        }
    }

    private fun ensurePositive(reply: FtpReply, verb: String) {
        if (!reply.isPositive) {
            throw FtpException(
                message = "FTP $verb failed with ${reply.code}: ${reply.message}",
                replyCode = reply.code,
                reply = reply,
                command = verb
            )
        }
    }

    private fun extractQuotedPath(message: String): String? {
        val first = message.indexOf('"')
        if (first < 0) return null
        val sb = StringBuilder()
        var i = first + 1
        while (i < message.length) {
            val ch = message[i]
            if (ch == '"') {
                if (i + 1 < message.length && message[i + 1] == '"') {
                    sb.append('"')
                    i += 2
                    continue
                }
                return sb.toString()
            }
            sb.append(ch)
            i++
        }
        return null
    }
}
