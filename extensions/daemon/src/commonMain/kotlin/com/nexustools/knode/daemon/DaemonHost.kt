package com.nexustools.knode.daemon

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.nulllogger.LoggerLevel
import com.nexustools.knode.nulllogger.NullLogger
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Standardized daemon-process host binding a [DaemonIpcService] onto [DaemonIpcBridge],
 * capturing [NullLogger] events and auto-publishing entries appended to [logBuffer], managing atomic
 * runtime metadata in `runtimeDir`, handling shutdown/OS signals, and returning [DaemonExitCodes].
 */
class DaemonHost(
    val bridge: DaemonIpcBridge = DaemonIpcBridge(),
    val service: DaemonIpcService,
    logBufferCapacity: Int = 2_000,
    val aliases: Map<String, List<String>> = emptyMap(),
    logBuffer: DaemonLogBuffer? = null,
    private val stderrWriter: ((String) -> Unit)? = null,
    val captureNullLogger: Boolean = true,
    val nullLoggerMinLevel: LoggerLevel? = null,
    val earlyCapture: DaemonEarlyLogCapture? = null
) {
    val logBuffer: DaemonLogBuffer = logBuffer ?: earlyCapture?.logBuffer ?: DaemonLogBuffer(logBufferCapacity)

    private val lock = KNodePlatformLock()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val shutdownDeferred = CompletableDeferred<Int>()
    private var activeContract: DaemonLaunchContract? = null
    private var logListenerDispose: (() -> Unit)? = null
    private var shutdownFlushDispose: (() -> Unit)? = null
    private var shutdownAfterResponseFlush: Boolean = false
    private var activeNullLoggerRelay: DaemonNullLoggerRelay? = null
    private var nullLoggerRelayDispose: (() -> Unit)? = null
    private var started: Boolean = false
    private var stopped: Boolean = false

    val isRunning: Boolean
        get() = lock.withLock { started && !stopped } && bridge.isServerRunning

    val contract: DaemonLaunchContract?
        get() = lock.withLock { activeContract }

    suspend fun start(contract: DaemonLaunchContract) {
        if (contract.endpointName.isBlank()) {
            throw DaemonUnsupportedException("DaemonLaunchContract.endpointName must not be blank.")
        }
        val shouldStart = lock.withLock {
            if (started) false
            else {
                started = true
                stopped = false
                activeContract = contract
                true
            }
        }
        if (!shouldStart) return

        val wrappedService = object : DaemonIpcService {
            override suspend fun health(): DaemonHealthSnapshot = service.health()

            override suspend fun metrics(): DaemonMetricsSnapshot = service.metrics()

            override suspend fun logs(
                minimumLevel: DaemonLogLevel,
                searchQuery: String,
                limit: Int
            ): List<DaemonLogEntry> {
                val serviceLogs = service.logs(minimumLevel, searchQuery, limit)
                if (serviceLogs.isNotEmpty()) return serviceLogs
                return logBuffer.filter(minimumLevel, searchQuery = searchQuery).takeLast(limit.coerceAtLeast(1))
            }

            override suspend fun getConfig(): Map<String, Any?> = service.getConfig()

            override suspend fun updateConfig(values: Map<String, Any?>): Boolean =
                service.updateConfig(values)

            override suspend fun triggerAction(actionId: String, payload: BinaryValue): Boolean =
                service.triggerAction(actionId, payload)

            override suspend fun shutdown(gracefulTimeoutMs: Long): Boolean {
                val accepted = service.shutdown(gracefulTimeoutMs)
                if (accepted) {
                    lock.withLock {
                        shutdownAfterResponseFlush = true
                    }
                }
                return accepted
            }
        }

        val shutdownOps = buildSet {
            add(DaemonIpcOp.SHUTDOWN)
            for (alias in aliases[DaemonIpcOp.SHUTDOWN].orEmpty()) {
                val trimmed = alias.trim()
                if (trimmed.isNotEmpty()) {
                    add(trimmed)
                }
            }
        }

        val relaySetup: Pair<DaemonNullLoggerRelay?, (() -> Unit)?> = if (captureNullLogger) {
            val existingEarly = earlyCapture
            if (existingEarly != null && existingEarly.logBuffer === logBuffer &&
                (nullLoggerMinLevel == null || existingEarly.minLevel == nullLoggerMinLevel)
            ) {
                DaemonNullLoggerRelay(logBuffer = logBuffer, minLevel = existingEarly.minLevel) to {
                    existingEarly.dispose()
                }
            } else {
                existingEarly?.dispose()
                val relay = DaemonNullLoggerRelay(logBuffer = logBuffer, minLevel = nullLoggerMinLevel)
                val disposeRelay = NullLogger.addRelay(relay)
                relay to disposeRelay
            }
        } else {
            earlyCapture?.dispose()
            null to null
        }
        lock.withLock {
            activeNullLoggerRelay = relaySetup.first
            nullLoggerRelayDispose = relaySetup.second
        }

        try {
            val serverStarted = bridge.startServerAsync(contract.endpointName, contract.runtimeDir)
            if (!serverStarted) {
                throw DaemonUnsupportedException(
                    "Failed to start daemon IPC server on endpoint '${contract.endpointName}'."
                )
            }
            val disposeFlush = bridge.onResponseFlushed { req, resp ->
                if (req.op !in shutdownOps || !resp.ok) return@onResponseFlushed
                val shouldStop = lock.withLock {
                    if (shutdownAfterResponseFlush) {
                        shutdownAfterResponseFlush = false
                        true
                    } else {
                        false
                    }
                }
                if (shouldStop) {
                    requestStop(DaemonExitCodes.OK)
                }
            }
            lock.withLock {
                shutdownFlushDispose = disposeFlush
            }
            bridge.serve(wrappedService, aliases)
            val disposeLog = logBuffer.onAppend { entry ->
                bridge.publishLog(entry)
            }
            lock.withLock {
                logListenerDispose = disposeLog
            }
            if (contract.runtimeDir.isNotBlank()) {
                PlatformDaemonHostMetadataSupport.writeMetadata(
                    contract = contract,
                    resolvedEndpoint = bridge.resolvedEndpoint ?: contract.endpointName,
                    state = DaemonLifecycleState.RUNNING
                )
            }
            bridge.publishState(DaemonLifecycleState.RUNNING, "Daemon host started")
        } catch (t: Throwable) {
            val (disposeLog, disposeFlush, disposeRelay) = lock.withLock {
                started = false
                shutdownAfterResponseFlush = false
                val dLog = logListenerDispose
                val dFlush = shutdownFlushDispose
                val dRelay = nullLoggerRelayDispose
                logListenerDispose = null
                shutdownFlushDispose = null
                nullLoggerRelayDispose = null
                activeNullLoggerRelay = null
                Triple(dLog, dFlush, dRelay)
            }
            disposeFlush?.invoke()
            disposeLog?.invoke()
            disposeRelay?.invoke()
            bridge.stopServer()
            throw t
        }
    }

    fun appendLog(
        level: DaemonLogLevel = DaemonLogLevel.INFO,
        source: String = "daemon",
        message: String,
        timestampMs: Long = KNodeEventLoop.default.hook.currentTimeMillis()
    ): DaemonLogEntry = logBuffer.append(
        level = level,
        source = source,
        message = message,
        timestampMs = timestampMs
    )

    fun requestStop(exitCode: Int = DaemonExitCodes.OK) {
        if (!shutdownDeferred.isCompleted) {
            shutdownDeferred.complete(exitCode)
        }
    }

    suspend fun awaitShutdown(): Int = shutdownDeferred.await()

    suspend fun run(
        contract: DaemonLaunchContract,
        registerSignalHandlers: Boolean = true,
        onStarted: (suspend (DaemonHost) -> Unit)? = null
    ): Int {
        if (contract.endpointName.isBlank()) {
            return DaemonExitCodes.CONFIG_ERROR
        }
        val signalDisposables = mutableListOf<KNodeDisposable>()
        var exitCode = DaemonExitCodes.OK
        try {
            try {
                start(contract)
            } catch (e: DaemonUnsupportedException) {
                recordDiagnosticError(
                    header = "DaemonHost failed to bind IPC endpoint '${contract.endpointName}': " +
                        "${e::class.simpleName ?: "DaemonUnsupportedException"}: ${e.message ?: "<no message>"}",
                    throwable = e
                )
                exitCode = DaemonExitCodes.IPC_BIND_FAILED
                return DaemonExitCodes.IPC_BIND_FAILED
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                recordDiagnosticError(
                    header = "DaemonHost failed during startup on endpoint '${contract.endpointName}': " +
                        "${t::class.simpleName ?: "Throwable"}: ${t.message ?: "<no message>"}",
                    throwable = t
                )
                exitCode = DaemonExitCodes.IPC_BIND_FAILED
                return DaemonExitCodes.IPC_BIND_FAILED
            }

            if (registerSignalHandlers) {
                val onSignal = KNodeEventListener {
                    scope.launch {
                        try {
                            service.shutdown(5_000L)
                        } finally {
                            requestStop(DaemonExitCodes.OK)
                        }
                    }
                }
                signalDisposables += KNodeProcess.subscribe("SIGINT", onSignal)
                signalDisposables += KNodeProcess.subscribe("SIGTERM", onSignal)
            }

            onStarted?.invoke(this)
            exitCode = awaitShutdown()
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            recordDiagnosticError(
                header = "DaemonHost crashed while running endpoint '${contract.endpointName}': " +
                    "${t::class.simpleName ?: "Throwable"}: ${t.message ?: "<no message>"}",
                throwable = t
            )
            exitCode = DaemonExitCodes.CRASH
        } finally {
            for (disp in signalDisposables) {
                disp.dispose()
            }
            stop(exitCode = exitCode)
        }
        return exitCode
    }

    private fun recordDiagnosticError(header: String, throwable: Throwable) {
        val stack = throwable.stackTraceToString()
        val message = "$header\n$stack"
        val relayWillCapture = lock.withLock {
            val relay = activeNullLoggerRelay
            relay != null && LoggerLevel.ERROR.value >= (relay.minLevel ?: NullLogger.minLevel()).value
        }
        NullLogger("daemon").error(header, throwable)
        if (!relayWillCapture) {
            appendLog(
                level = DaemonLogLevel.ERROR,
                source = "daemon",
                message = message
            )
        }
        val stderrText = if (message.endsWith('\n')) message else "$message\n"
        val customWriter = stderrWriter
        if (customWriter != null) {
            customWriter(stderrText)
        } else {
            writeDefaultStderr(stderrText)
        }
    }

    private fun writeDefaultStderr(text: String) {
        val stderr = KNodeProcess.stderr
        if (!stderr.isWritable) return
        try {
            stderr.write(text)
        } catch (e: KNodeException) {
            appendLog(
                level = DaemonLogLevel.WARN,
                source = "daemon",
                message = "Unable to mirror diagnostic error to process stderr (${e.code}): ${e.message ?: "write failed"}"
            )
        }
    }

    fun stop(exitCode: Int = DaemonExitCodes.OK, reason: String? = "Daemon host stopped") {
        val (contractSnapshot, disposeLog, disposeFlush, disposeRelay) = lock.withLock {
            if (stopped) {
                null
            } else {
                stopped = true
                shutdownAfterResponseFlush = false
                val c = activeContract
                val dLog = logListenerDispose
                val dFlush = shutdownFlushDispose
                val dRelay = nullLoggerRelayDispose
                logListenerDispose = null
                shutdownFlushDispose = null
                nullLoggerRelayDispose = null
                activeNullLoggerRelay = null
                StopCleanup(c, dLog, dFlush, dRelay)
            }
        } ?: return
        disposeRelay?.invoke()
        disposeFlush?.invoke()
        disposeLog?.invoke()
        if (bridge.isServerRunning) {
            bridge.publishState(DaemonLifecycleState.STOPPED, reason)
        }
        if (contractSnapshot != null && contractSnapshot.runtimeDir.isNotBlank()) {
            PlatformDaemonHostMetadataSupport.clearMetadata(contractSnapshot)
        }
        bridge.stopServer()
        if (!shutdownDeferred.isCompleted) {
            shutdownDeferred.complete(exitCode)
        }
        scope.cancel()
    }

    private data class StopCleanup(
        val contract: DaemonLaunchContract?,
        val disposeLog: (() -> Unit)?,
        val disposeFlush: (() -> Unit)?,
        val disposeRelay: (() -> Unit)?
    )

    companion object {
        fun installEarlyLogCapture(
            capacity: Int = 2_000,
            minLevel: LoggerLevel? = null
        ): DaemonEarlyLogCapture {
            val buffer = DaemonLogBuffer(capacity)
            val relay = DaemonNullLoggerRelay(logBuffer = buffer, minLevel = minLevel)
            val dispose = NullLogger.addRelay(relay)
            return DaemonEarlyLogCapture(
                logBuffer = buffer,
                disposeRelay = dispose,
                minLevel = minLevel
            )
        }
        suspend fun run(
            args: List<String>,
            service: DaemonIpcService,
            env: Map<String, String> = KNodeProcess.env,
            defaultEndpoint: String = "",
            bridge: DaemonIpcBridge = DaemonIpcBridge(),
            aliases: Map<String, List<String>> = emptyMap(),
            logBufferCapacity: Int = 2_000,
            registerSignalHandlers: Boolean = true,
            logBuffer: DaemonLogBuffer? = null,
            stderrWriter: ((String) -> Unit)? = null,
            captureNullLogger: Boolean = true,
            nullLoggerMinLevel: LoggerLevel? = null,
            earlyCapture: DaemonEarlyLogCapture? = null
        ): Int {
            val contract = try {
                DaemonLaunchContract.parse(args = args, env = env, defaultEndpoint = defaultEndpoint)
            } catch (_: DaemonUnsupportedException) {
                return DaemonExitCodes.CONFIG_ERROR
            }
            return run(
                contract = contract,
                service = service,
                bridge = bridge,
                aliases = aliases,
                logBufferCapacity = logBufferCapacity,
                registerSignalHandlers = registerSignalHandlers,
                logBuffer = logBuffer,
                stderrWriter = stderrWriter,
                captureNullLogger = captureNullLogger,
                nullLoggerMinLevel = nullLoggerMinLevel,
                earlyCapture = earlyCapture
            )
        }

        suspend fun run(
            contract: DaemonLaunchContract,
            service: DaemonIpcService,
            bridge: DaemonIpcBridge = DaemonIpcBridge(),
            aliases: Map<String, List<String>> = emptyMap(),
            logBufferCapacity: Int = 2_000,
            registerSignalHandlers: Boolean = true,
            logBuffer: DaemonLogBuffer? = null,
            stderrWriter: ((String) -> Unit)? = null,
            captureNullLogger: Boolean = true,
            nullLoggerMinLevel: LoggerLevel? = null,
            earlyCapture: DaemonEarlyLogCapture? = null
        ): Int {
            val host = DaemonHost(
                bridge = bridge,
                service = service,
                logBufferCapacity = logBufferCapacity,
                aliases = aliases,
                logBuffer = logBuffer,
                stderrWriter = stderrWriter,
                captureNullLogger = captureNullLogger,
                nullLoggerMinLevel = nullLoggerMinLevel,
                earlyCapture = earlyCapture
            )
            return host.run(
                contract = contract,
                registerSignalHandlers = registerSignalHandlers
            )
        }
    }
}
