package com.nexustools.knode.ftp.server

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.ftp.common.FtpAddressCodec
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
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.tls.KNodeTls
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
import kotlin.coroutines.CoroutineContext

/**
 * Per-connection RFC 959/2228/2428/3659/4217 FTP session state machine running over `knode`
 * `net`/`tls` duplex sockets with `AUTH TLS`, `PASV`/`EPSV`/`PORT`/`EPRT`, `LIST`/`MLSD`,
 * `RETR`/`STOR`/`APPE`, `REST` resume, and `RNFR`/`RNTO`.
 */
class FtpServerSession internal constructor(
    initialSocket: KNodeDuplex,
    private val server: FtpServer,
    private val options: FtpServerOptions,
    private val authenticator: FtpAuthenticator,
    private val filesystem: FtpFilesystem,
    private val eventLoop: KNodeEventLoop
) {
    private val lock = KNodePlatformLock()
    private val codec = FtpControlCodec()
    private val loopDispatcher = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            eventLoop.enqueuePendingCallback {
                eventLoop.withCurrent { block.run() }
            }
        }
    }
    private val sessionScope = CoroutineScope(SupervisorJob() + loopDispatcher)

    private var controlSocket: KNodeDuplex = initialSocket
    private val controlDisposables = mutableListOf<KNodeDisposable>()
    private val commandQueue = ArrayDeque<FtpCommand>()
    private var processingCommand = false
    private var closedFlag = false

    private var tlsActiveFlag: Boolean = options.security == FtpSecurityMode.IMPLICIT_TLS
    private var protectionLevel: FtpProtectionLevel = FtpProtectionLevel.CLEAR
    private var pendingUsername: String? = null
    private var authResult: FtpAuthResult? = null
    private val activeFilesystem: FtpFilesystem
        get() = authResult?.filesystem ?: filesystem
    private var currentDir: String = "/"
    private var transferMode: FtpTransferMode = FtpTransferMode.BINARY
    private var restartOffset: Long = 0L
    private var renameFromPath: String? = null
    private var idleTimer: KNodeTimerHandle? = null

    private var passiveServer: KNodeNetServer? = null
    private var passiveSocketPromise: KNodePromiseResolvers<KNodeDuplex>? = null
    private var activeEndpoint: FtpAddressCodec.Endpoint? = null
    private var activeDataSocket: KNodeDuplex? = null
    private var transferAborted = false

    val remoteAddress: String?
        get() = (controlSocket as? KNodeNetSocket)?.remoteAddress

    val username: String?
        get() = lock.withLock { authResult?.principal }

    val cwd: String
        get() = lock.withLock { currentDir }

    val isTlsActive: Boolean
        get() = lock.withLock { tlsActiveFlag }

    val isClosed: Boolean
        get() = lock.withLock { closedFlag }

    internal fun start() {
        attachControlSocket(controlSocket)
        resetIdleTimer()
        sendReply(FtpReply.single(FtpReplyCode.SERVICE_READY.code, options.greeting))
    }

    fun close(): KNodePromise<Unit> {
        val already = lock.withLock {
            if (closedFlag) true else {
                closedFlag = true
                false
            }
        }
        if (already) return KNodePromise.resolve(Unit, eventLoop)
        cancelIdleTimer()
        detachControlListeners()
        closeDataResources()
        sessionScope.cancel()
        val p = controlSocket.close()
        server.onSessionClosed(this)
        return p
    }

    private fun netModule(): KNodeNetModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.NET) as? KNodeNetModule) ?: KNodeNet

    private fun tlsModule(): KNodeTlsModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.TLS) as? KNodeTlsModule) ?: KNodeTls

    private fun attachControlSocket(sock: KNodeDuplex) {
        detachControlListeners()
        controlSocket = sock
        val d1 = sock.onData { buf ->
            resetIdleTimer()
            codec.feed(buf)
            val cmds = codec.drainCommands()
            for (cmd in cmds) {
                if (cmd.canonicalVerb == FtpCommand.ABOR) {
                    handleAbortOutOfBand()
                } else {
                    enqueueCommand(cmd)
                }
            }
        }
        val d2 = sock.onError { err ->
            server.emit("error", err)
            close()
        }
        val d3 = sock.onEnd {
            close()
        }
        val d4 = sock.onClose {
            close()
        }
        lock.withLock {
            controlDisposables.addAll(listOf(d1, d2, d3, d4))
        }
    }

    private fun detachControlListeners() {
        val copy = lock.withLock {
            val l = controlDisposables.toList()
            controlDisposables.clear()
            l
        }
        for (d in copy) d.dispose()
    }

    private fun enqueueCommand(cmd: FtpCommand) {
        val startNow = lock.withLock {
            if (closedFlag) {
                false
            } else {
                commandQueue.addLast(cmd)
                if (processingCommand) {
                    false
                } else {
                    processingCommand = true
                    true
                }
            }
        }
        if (startNow) {
            pumpCommands()
        }
    }

    private fun pumpCommands() {
        val next = lock.withLock {
            if (closedFlag || commandQueue.isEmpty()) {
                processingCommand = false
                null
            } else {
                commandQueue.removeFirst()
            }
        } ?: return

        KNodePromise.async(sessionScope, eventLoop) {
            handleCommand(next)
        }.catchError { err ->
            val ftpErr = err as? FtpException
            val code = ftpErr?.replyCode ?: FtpReplyCode.REQUESTED_ACTION_ABORTED_LOCAL_ERROR.code
            sendReply(FtpReply.single(code, ftpErr?.message ?: err.message ?: "Internal server error"))
        }.finallyDo {
            pumpCommands()
        }
    }

    private suspend fun handleCommand(cmd: FtpCommand) {
        server.emit("command", this, cmd)
        val verb = cmd.canonicalVerb
        val arg = cmd.argument

        // Unauthenticated commands allowed before login
        when (verb) {
            FtpCommand.AUTH -> {
                handleAuthTls(arg)
                return
            }
            FtpCommand.PBSZ -> {
                if (!tlsActiveFlag) {
                    sendReply(FtpReply.of(FtpReplyCode.BAD_SEQUENCE_OF_COMMANDS, "AUTH TLS required before PBSZ"))
                } else {
                    sendReply(FtpReply.single(FtpReplyCode.COMMAND_OK.code, "PBSZ=0"))
                }
                return
            }
            FtpCommand.PROT -> {
                handleProt(arg)
                return
            }
            FtpCommand.FEAT -> {
                handleFeat()
                return
            }
            FtpCommand.OPTS -> {
                handleOpts(arg)
                return
            }
            FtpCommand.SYST -> {
                sendReply(FtpReply.of(FtpReplyCode.NAME_SYSTEM_TYPE))
                return
            }
            FtpCommand.NOOP -> {
                sendReply(FtpReply.of(FtpReplyCode.COMMAND_OK))
                return
            }
            FtpCommand.QUIT -> {
                sendReply(FtpReply.of(FtpReplyCode.SERVICE_CLOSING_CONTROL))
                try {
                    controlSocket.flush().await()
                    controlSocket.end().await()
                } catch (err: Exception) {
                    if (err is CancellationException) throw err
                    val msg = err.message.orEmpty()
                    val benignClose = msg.contains("closed", ignoreCase = true) ||
                        msg.contains("ECONNRESET", ignoreCase = true) ||
                        msg.contains("EPIPE", ignoreCase = true) ||
                        msg.contains("EOF", ignoreCase = true)
                    if (!benignClose && server.listenerCount("error") > 0) {
                        server.emit("error", err)
                    }
                } finally {
                    close()
                }
                return
            }
            FtpCommand.USER -> {
                handleUser(arg)
                return
            }
            FtpCommand.PASS -> {
                handlePass(arg)
                return
            }
            FtpCommand.ACCT -> {
                sendReply(FtpReply.of(FtpReplyCode.COMMAND_OK))
                return
            }
        }

        val auth = authResult
        if (auth == null || !auth.authenticated) {
            sendReply(FtpReply.of(FtpReplyCode.NOT_LOGGED_IN))
            return
        }

        when (verb) {
            FtpCommand.TYPE -> handleType(arg)
            FtpCommand.MODE -> sendReply(FtpReply.of(FtpReplyCode.COMMAND_OK, "Mode set to S"))
            FtpCommand.STRU -> sendReply(FtpReply.of(FtpReplyCode.COMMAND_OK, "Structure set to F"))
            FtpCommand.PWD, FtpCommand.XPWD -> sendReply(
                FtpReply.single(FtpReplyCode.PATHNAME_CREATED.code, "\"${escapeQuotes(currentDir)}\" is current directory.")
            )
            FtpCommand.CWD, FtpCommand.XCWD -> handleCwd(arg ?: "/")
            FtpCommand.CDUP -> handleCwd("..")
            FtpCommand.MKD, FtpCommand.XMKD -> handleMkd(arg, auth)
            FtpCommand.RMD, FtpCommand.XRMD -> handleRmd(arg, auth)
            FtpCommand.DELE -> handleDele(arg, auth)
            FtpCommand.RNFR -> handleRnfr(arg, auth)
            FtpCommand.RNTO -> handleRnto(arg, auth)
            FtpCommand.SIZE -> handleSize(arg)
            FtpCommand.MDTM -> handleMdtm(arg)
            FtpCommand.REST -> handleRest(arg)
            FtpCommand.PASV -> handlePasv()
            FtpCommand.EPSV -> handleEpsv(arg)
            FtpCommand.PORT -> handlePort(arg)
            FtpCommand.EPRT -> handleEprt(arg)
            FtpCommand.LIST -> handleList(arg, namesOnly = false, machine = false)
            FtpCommand.NLST -> handleList(arg, namesOnly = true, machine = false)
            FtpCommand.MLSD -> handleList(arg, namesOnly = false, machine = true)
            FtpCommand.MLST -> handleMlst(arg)
            FtpCommand.RETR -> handleRetr(arg)
            FtpCommand.STOR -> handleStor(arg, append = false, auth = auth)
            FtpCommand.APPE -> handleStor(arg, append = true, auth = auth)
            else -> sendReply(FtpReply.of(FtpReplyCode.COMMAND_NOT_IMPLEMENTED, "Command '$verb' not implemented"))
        }
    }

    private suspend fun handleAuthTls(arg: String?) {
        val mech = arg?.trim()?.uppercase() ?: ""
        if (mech != "TLS" && mech != "SSL") {
            sendReply(FtpReply.of(FtpReplyCode.COMMAND_NOT_IMPLEMENTED_FOR_PARAMETER, "Unsupported AUTH mechanism"))
            return
        }
        if (tlsActiveFlag) {
            sendReply(FtpReply.of(FtpReplyCode.BAD_SEQUENCE_OF_COMMANDS, "TLS already active"))
            return
        }
        if (options.security == FtpSecurityMode.PLAIN) {
            sendReply(FtpReply.of(FtpReplyCode.COMMAND_NOT_IMPLEMENTED, "TLS not enabled on this server"))
            return
        }
        controlSocket.pause()
        detachControlListeners()
        val leftover = codec.drainBufferedLeftoverBytes()
        codec.reset()
        sendReply(FtpReply.of(FtpReplyCode.AUTH_OK))
        controlSocket.flush().await()
        val upgraded = KNodeTlsUpgrade.upgradeServer(
            socket = controlSocket,
            initialBufferedBytes = leftover,
            tlsOptions = options.tlsOptions,
            eventLoop = eventLoop
        ).await()
        tlsActiveFlag = true
        attachControlSocket(upgraded)
    }

    private fun handleProt(arg: String?) {
        val code = arg?.trim()?.uppercase() ?: ""
        when (code) {
            "C" -> {
                protectionLevel = FtpProtectionLevel.CLEAR
                sendReply(FtpReply.of(FtpReplyCode.COMMAND_OK, "Protection level set to Clear"))
            }
            "P" -> {
                if (!tlsActiveFlag) {
                    sendReply(FtpReply.of(FtpReplyCode.BAD_SEQUENCE_OF_COMMANDS, "AUTH TLS required for PROT P"))
                } else {
                    protectionLevel = FtpProtectionLevel.PRIVATE
                    sendReply(FtpReply.of(FtpReplyCode.COMMAND_OK, "Protection level set to Private"))
                }
            }
            else -> sendReply(FtpReply.of(FtpReplyCode.REQUESTED_PROT_LEVEL_NOT_SUPPORTED))
        }
    }

    private fun handleFeat() {
        val feats = mutableListOf(
            "Extensions supported:",
            " UTF8",
            " SIZE",
            " MDTM",
            " REST STREAM",
            " MLST type*;size*;sizd*;modify*;perm*;",
            " MLSD",
            " EPRT",
            " EPSV",
            " TVFS"
        )
        if (options.security != FtpSecurityMode.PLAIN) {
            feats.add(" AUTH TLS")
            feats.add(" PBSZ")
            feats.add(" PROT")
        }
        feats.add("End")
        sendReply(FtpReply(FtpReplyCode.SYSTEM_STATUS.code, feats))
    }

    private fun handleOpts(arg: String?) {
        val norm = arg?.trim()?.uppercase() ?: ""
        if (norm == "UTF8 ON" || norm == "UTF-8 ON" || norm.startsWith("MLST")) {
            sendReply(FtpReply.of(FtpReplyCode.COMMAND_OK, "Options accepted"))
        } else {
            sendReply(FtpReply.of(FtpReplyCode.SYNTAX_ERROR_PARAMETER, "Unsupported OPTS argument"))
        }
    }

    private suspend fun handleUser(arg: String?) {
        if (options.security == FtpSecurityMode.EXPLICIT_TLS_REQUIRED && !tlsActiveFlag) {
            sendReply(FtpReply.of(FtpReplyCode.NOT_LOGGED_IN, "TLS required before login (issue AUTH TLS)"))
            return
        }
        val user = arg?.trim()
        if (user.isNullOrEmpty()) {
            sendReply(FtpReply.of(FtpReplyCode.SYNTAX_ERROR_PARAMETER, "Missing username"))
            return
        }
        pendingUsername = user
        authResult = null
        if (user.equals("anonymous", ignoreCase = true) && options.allowAnonymous) {
            val res = FtpAuthResult.success(principal = "anonymous")
            authResult = res
            currentDir = res.homeDirectory
            server.emit("login", this, res)
            sendReply(FtpReply.of(FtpReplyCode.USER_LOGGED_IN, "Anonymous login ok"))
        } else {
            sendReply(FtpReply.of(FtpReplyCode.USER_NAME_OK_NEED_PASSWORD, "Password required for $user"))
        }
    }

    private suspend fun handlePass(arg: String?) {
        val user = pendingUsername
        if (user == null) {
            sendReply(FtpReply.of(FtpReplyCode.BAD_SEQUENCE_OF_COMMANDS, "Login with USER first"))
            return
        }
        val pass = arg ?: ""
        val res = if (user.equals("anonymous", ignoreCase = true) && options.allowAnonymous) {
            FtpAuthResult.success(principal = "anonymous")
        } else {
            authenticator.authenticate(user, pass, remoteAddress)
        }
        if (res.authenticated) {
            authResult = res
            currentDir = res.homeDirectory
            server.emit("login", this, res)
            sendReply(FtpReply.of(FtpReplyCode.USER_LOGGED_IN, "User ${res.principal ?: user} logged in"))
        } else {
            authResult = null
            sendReply(FtpReply.of(FtpReplyCode.NOT_LOGGED_IN, res.rejectionMessage ?: "Login incorrect"))
        }
    }

    private fun handleType(arg: String?) {
        val code = arg?.trim()?.split(' ')?.firstOrNull()?.uppercase() ?: ""
        val mode = FtpTransferMode.fromTypeCode(code)
        if (mode == null) {
            sendReply(FtpReply.of(FtpReplyCode.COMMAND_NOT_IMPLEMENTED_FOR_PARAMETER, "Unsupported TYPE $arg"))
        } else {
            transferMode = mode
            sendReply(FtpReply.of(FtpReplyCode.COMMAND_OK, "Type set to ${mode.typeCode}"))
        }
    }

    private suspend fun handleCwd(target: String) {
        val next = activeFilesystem.resolvePath(currentDir, target)
        val st = activeFilesystem.stat(next)
        if (st == null || !st.isDirectory) {
            sendReply(FtpReply.of(FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE, "Directory not found: $next"))
        } else {
            currentDir = next
            sendReply(FtpReply.of(FtpReplyCode.REQUESTED_FILE_ACTION_OK, "Directory changed to $currentDir"))
        }
    }

    private suspend fun handleMkd(arg: String?, auth: FtpAuthResult) {
        if (auth.readOnly) {
            sendReply(FtpReply.of(FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE, "Read-only account"))
            return
        }
        val target = activeFilesystem.resolvePath(currentDir, arg ?: "")
        if (activeFilesystem.mkdir(target)) {
            sendReply(FtpReply.single(FtpReplyCode.PATHNAME_CREATED.code, "\"${escapeQuotes(target)}\" created."))
        } else {
            sendReply(FtpReply.of(FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE, "Unable to create directory $target"))
        }
    }

    private suspend fun handleRmd(arg: String?, auth: FtpAuthResult) {
        if (auth.readOnly) {
            sendReply(FtpReply.of(FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE, "Read-only account"))
            return
        }
        val target = activeFilesystem.resolvePath(currentDir, arg ?: "")
        if (activeFilesystem.rmdir(target)) {
            sendReply(FtpReply.of(FtpReplyCode.REQUESTED_FILE_ACTION_OK, "Directory removed"))
        } else {
            sendReply(FtpReply.of(FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE, "Unable to remove directory $target"))
        }
    }

    private suspend fun handleDele(arg: String?, auth: FtpAuthResult) {
        if (auth.readOnly) {
            sendReply(FtpReply.of(FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE, "Read-only account"))
            return
        }
        val target = activeFilesystem.resolvePath(currentDir, arg ?: "")
        if (activeFilesystem.delete(target)) {
            sendReply(FtpReply.of(FtpReplyCode.REQUESTED_FILE_ACTION_OK, "File deleted"))
        } else {
            sendReply(FtpReply.of(FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE, "File not found: $target"))
        }
    }

    private suspend fun handleRnfr(arg: String?, auth: FtpAuthResult) {
        if (auth.readOnly) {
            sendReply(FtpReply.of(FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE, "Read-only account"))
            return
        }
        val target = activeFilesystem.resolvePath(currentDir, arg ?: "")
        if (activeFilesystem.stat(target) == null) {
            sendReply(FtpReply.of(FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE, "Source not found: $target"))
        } else {
            renameFromPath = target
            sendReply(FtpReply.of(FtpReplyCode.REQUESTED_FILE_ACTION_PENDING_INFO, "Ready for RNTO"))
        }
    }

    private suspend fun handleRnto(arg: String?, auth: FtpAuthResult) {
        val from = renameFromPath
        renameFromPath = null
        if (from == null) {
            sendReply(FtpReply.of(FtpReplyCode.BAD_SEQUENCE_OF_COMMANDS, "RNFR required before RNTO"))
            return
        }
        if (auth.readOnly) {
            sendReply(FtpReply.of(FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE, "Read-only account"))
            return
        }
        val to = activeFilesystem.resolvePath(currentDir, arg ?: "")
        if (activeFilesystem.rename(from, to)) {
            sendReply(FtpReply.of(FtpReplyCode.REQUESTED_FILE_ACTION_OK, "Rename successful"))
        } else {
            sendReply(FtpReply.of(FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE, "Rename failed"))
        }
    }

    private suspend fun handleSize(arg: String?) {
        val target = activeFilesystem.resolvePath(currentDir, arg ?: "")
        val st = activeFilesystem.stat(target)
        if (st == null || st.isDirectory) {
            sendReply(FtpReply.of(FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE, "Not a regular file: $target"))
        } else {
            sendReply(FtpReply.single(FtpReplyCode.FILE_STATUS.code, st.size.toString()))
        }
    }

    private suspend fun handleMdtm(arg: String?) {
        val target = activeFilesystem.resolvePath(currentDir, arg ?: "")
        val st = activeFilesystem.stat(target)
        if (st == null || st.isDirectory) {
            sendReply(FtpReply.of(FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE, "File not found: $target"))
        } else {
            val stamp = st.modifiedAtRaw ?: FtpListParser.formatMlsxTimestamp(st.modifiedAt ?: 0L)
            sendReply(FtpReply.single(FtpReplyCode.FILE_STATUS.code, stamp))
        }
    }

    private fun handleRest(arg: String?) {
        val offset = arg?.trim()?.toLongOrNull()
        if (offset == null || offset < 0L) {
            sendReply(FtpReply.of(FtpReplyCode.SYNTAX_ERROR_PARAMETER, "Invalid REST offset"))
        } else {
            restartOffset = offset
            sendReply(FtpReply.of(FtpReplyCode.REQUESTED_FILE_ACTION_PENDING_INFO, "Restarting at $offset"))
        }
    }

    private suspend fun handlePasv() {
        val port = startPassiveListener()
        val host = options.passivePublicHost
            ?: (controlSocket as? KNodeNetSocket)?.localAddress
            ?: options.host
        val ipv4 = if ('.' in host && ':' !in host) host else "127.0.0.1"
        sendReply(FtpAddressCodec.formatPasvReply(ipv4, port))
    }

    private suspend fun handleEpsv(arg: String?) {
        if (arg != null && arg.trim().equals("ALL", ignoreCase = true)) {
            sendReply(FtpReply.of(FtpReplyCode.COMMAND_OK, "EPSV ALL ok"))
            return
        }
        val port = startPassiveListener()
        sendReply(FtpAddressCodec.formatEpsvReply(port))
    }

    private fun handlePort(arg: String?) {
        if (!options.allowActiveMode) {
            sendReply(FtpReply.of(FtpReplyCode.COMMAND_NOT_IMPLEMENTED, "Active mode disabled"))
            return
        }
        closeDataResources()
        activeEndpoint = FtpAddressCodec.decodePort(arg ?: "")
        sendReply(FtpReply.of(FtpReplyCode.COMMAND_OK, "PORT command successful"))
    }

    private fun handleEprt(arg: String?) {
        if (!options.allowActiveMode) {
            sendReply(FtpReply.of(FtpReplyCode.COMMAND_NOT_IMPLEMENTED, "Active mode disabled"))
            return
        }
        closeDataResources()
        activeEndpoint = FtpAddressCodec.decodeEprt(arg ?: "")
        sendReply(FtpReply.of(FtpReplyCode.COMMAND_OK, "EPRT command successful"))
    }

    private suspend fun handleMlst(arg: String?) {
        val target = if (arg.isNullOrBlank()) currentDir else activeFilesystem.resolvePath(currentDir, arg)
        val entry = activeFilesystem.stat(target)
        if (entry == null) {
            sendReply(FtpReply.of(FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE, "Path not found: $target"))
        } else {
            val factLine = " " + FtpListParser.formatMlsxLine(entry)
            sendReply(FtpReply(FtpReplyCode.REQUESTED_FILE_ACTION_OK.code, listOf("Listing $target", factLine, "End")))
        }
    }

    private suspend fun handleList(arg: String?, namesOnly: Boolean, machine: Boolean) {
        val rawArg = arg?.trim().orEmpty()
        val effectiveTarget = if (rawArg.startsWith("-")) "" else rawArg
        val target = if (effectiveTarget.isEmpty()) currentDir else activeFilesystem.resolvePath(currentDir, effectiveTarget)
        val entries = activeFilesystem.list(target)
        val text = buildListingPayload(entries, namesOnly, machine)
        val dataSock = acquireDataSocket(FtpCommand.LIST)
        sendReply(FtpReply.of(FtpReplyCode.FILE_STATUS_OK_OPENING_DATA, "Here comes the directory listing"))
        try {
            if (text.isNotEmpty()) {
                dataSock.write(KNodeBuffer.from(text, KNodeBufferEncoding.UTF8))
            }
            dataSock.end().await()
            dataSock.dispose()
            sendReply(FtpReply.of(FtpReplyCode.CLOSING_DATA_CONNECTION, "Directory send OK"))
        } catch (err: Throwable) {
            dataSock.dispose()
            sendReply(FtpReply.of(FtpReplyCode.CONNECTION_CLOSED_TRANSFER_ABORTED, err.message ?: "Listing failed"))
        }
    }

    private suspend fun handleRetr(arg: String?) {
        val offset = restartOffset
        restartOffset = 0L
        val target = activeFilesystem.resolvePath(currentDir, arg ?: "")
        val readable = activeFilesystem.openRead(target, offset)
        val dataSock = acquireDataSocket(FtpCommand.RETR)
        transferAborted = false
        server.emit("transferStart", this, FtpCommand.RETR, target, offset)
        sendReply(FtpReply.of(FtpReplyCode.FILE_STATUS_OK_OPENING_DATA, "Opening data connection for $target"))
        try {
            val transferred = readable.pipe(dataSock, endDestination = true).await()
            dataSock.dispose()
            if (!transferAborted) {
                server.emit("transferComplete", this, FtpCommand.RETR, target, transferred)
                sendReply(FtpReply.of(FtpReplyCode.CLOSING_DATA_CONNECTION, "Transfer complete"))
            }
        } catch (err: Throwable) {
            readable.dispose()
            dataSock.dispose()
            if (!transferAborted) {
                sendReply(FtpReply.of(FtpReplyCode.CONNECTION_CLOSED_TRANSFER_ABORTED, err.message ?: "Transfer aborted"))
            }
        }
    }

    private suspend fun handleStor(arg: String?, append: Boolean, auth: FtpAuthResult) {
        val offset = if (append) 0L else restartOffset
        restartOffset = 0L
        if (auth.readOnly) {
            sendReply(FtpReply.of(FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE, "Read-only account"))
            return
        }
        val target = activeFilesystem.resolvePath(currentDir, arg ?: "")
        val writable = activeFilesystem.openWrite(target, offset, append)
        val dataSock = acquireDataSocket(if (append) FtpCommand.APPE else FtpCommand.STOR)
        transferAborted = false
        server.emit("transferStart", this, if (append) FtpCommand.APPE else FtpCommand.STOR, target, offset)
        sendReply(FtpReply.of(FtpReplyCode.FILE_STATUS_OK_OPENING_DATA, "Ok to send data"))
        try {
            val transferred = dataSock.pipe(writable, endDestination = true).await()
            dataSock.dispose()
            if (!transferAborted) {
                server.emit("transferComplete", this, if (append) FtpCommand.APPE else FtpCommand.STOR, target, transferred)
                sendReply(FtpReply.of(FtpReplyCode.CLOSING_DATA_CONNECTION, "Transfer complete"))
            }
        } catch (err: Throwable) {
            writable.dispose()
            dataSock.dispose()
            if (!transferAborted) {
                sendReply(FtpReply.of(FtpReplyCode.CONNECTION_CLOSED_TRANSFER_ABORTED, err.message ?: "Upload failed"))
            }
        }
    }

    private suspend fun startPassiveListener(): Int {
        closeDataResources()
        val bindHost = options.host
        val serverSock: KNodeNetServer = if (protectionLevel == FtpProtectionLevel.PRIVATE) {
            tlsModule().createServer(options.tlsOptions)
        } else {
            netModule().createServer()
        }
        val sockResolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
        passiveServer = serverSock
        passiveSocketPromise = sockResolvers

        var accepted = false
        serverSock.onConnection { incoming ->
            if (!accepted) {
                accepted = true
                activeDataSocket = incoming
                serverSock.close()
                sockResolvers.resolve(incoming)
            } else {
                incoming.dispose()
            }
        }
        serverSock.onError { err ->
            if (!accepted) {
                sockResolvers.reject(err)
            }
            serverSock.close()
        }

        val portRange = options.passivePortRange
        val listenPort = if (portRange.first > 0 && portRange.last >= portRange.first) {
            portRange.first
        } else {
            0
        }
        val boundResolvers = KNodePromise.withResolvers<Int>(eventLoop)
        serverSock.onListening {
            val port = serverSock.address()?.port ?: 0
            boundResolvers.resolve(port)
        }
        serverSock.listen(KNodeNetListenOptions(port = listenPort, host = bindHost))
        return boundResolvers.promise.await()
    }

    private suspend fun acquireDataSocket(verb: String): KNodeDuplex {
        val passivePromise = passiveSocketPromise
        if (passivePromise != null) {
            return passivePromise.promise.await()
        }
        val active = activeEndpoint
        if (active != null) {
            val resolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
            if (protectionLevel == FtpProtectionLevel.PRIVATE) {
                val tlsSock = tlsModule().connect(
                    com.nexustools.knode.model.KNodeTlsConnectOptions(
                        port = active.port,
                        host = active.host,
                        rejectUnauthorized = options.tlsOptions.rejectUnauthorized
                    )
                )
                tlsSock.onSecureConnect {
                    activeDataSocket = tlsSock
                    resolvers.resolve(tlsSock)
                }
                tlsSock.onError { err -> resolvers.reject(err) }
            } else {
                val netSock = netModule().connect(KNodeNetConnectOptions(port = active.port, host = active.host, noDelay = true))
                netSock.onConnect {
                    activeDataSocket = netSock
                    resolvers.resolve(netSock)
                }
                netSock.onError { err -> resolvers.reject(err) }
            }
            return resolvers.promise.await()
        }
        throw FtpException("No data connection established (send PASV/EPSV or PORT/EPRT first)", FtpReplyCode.CANNOT_OPEN_DATA_CONNECTION.code, command = verb)
    }

    private fun handleAbortOutOfBand() {
        transferAborted = true
        closeDataResources()
        sendReply(FtpReply.of(FtpReplyCode.CONNECTION_CLOSED_TRANSFER_ABORTED, "Transfer aborted"))
        sendReply(FtpReply.of(FtpReplyCode.CLOSING_DATA_CONNECTION, "ABOR successful"))
    }

    private fun closeDataResources() {
        val pSrv = passiveServer
        passiveServer = null
        passiveSocketPromise = null
        pSrv?.close()
        activeEndpoint = null
        val dSock = activeDataSocket
        activeDataSocket = null
        dSock?.dispose()
    }

    private fun buildListingPayload(entries: List<FtpFileEntry>, namesOnly: Boolean, machine: Boolean): String {
        if (entries.isEmpty()) return ""
        return buildString {
            for (entry in entries) {
                when {
                    namesOnly -> append(entry.name)
                    machine -> append(FtpListParser.formatMlsxLine(entry))
                    else -> append(FtpListParser.formatUnixLine(entry))
                }
                append("\r\n")
            }
        }
    }

    private fun sendReply(reply: FtpReply) {
        if (lock.withLock { closedFlag }) return
        controlSocket.write(KNodeBuffer.wrap(FtpControlCodec.encodeReply(reply)))
    }

    private fun resetIdleTimer() {
        cancelIdleTimer()
        val timeout = options.idleTimeoutMs
        if (timeout <= 0L || lock.withLock { closedFlag }) return
        val handle = eventLoop.setTimeout(timeout) {
            sendReply(FtpReply.of(FtpReplyCode.SERVICE_NOT_AVAILABLE, "Idle timeout"))
            controlSocket.flush().finallyDo {
                controlSocket.end().finallyDo { close() }
            }
        }
        handle.unref()
        idleTimer = handle
    }

    private fun cancelIdleTimer() {
        idleTimer?.cancel()
        idleTimer = null
    }

    private fun escapeQuotes(path: String): String = path.replace("\"", "\"\"")
}
