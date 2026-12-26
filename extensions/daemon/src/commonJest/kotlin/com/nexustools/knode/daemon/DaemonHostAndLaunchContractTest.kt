package com.nexustools.knode.daemon

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.LoggerLevel
import com.nexustools.knode.nulllogger.NullLogger
import com.nexustools.knode.nulllogger.SilentLoggerBackend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withTimeout

private class InMemoryHostDaemonService(
    private val logBufferProvider: () -> DaemonLogBuffer
) : DaemonIpcService {
    var configMap = linkedMapOf<String, Any?>("logLevel" to "INFO")
    var shutdownCalled = false

    override suspend fun health(): DaemonHealthSnapshot = DaemonHealthSnapshot(
        state = DaemonLifecycleState.RUNNING,
        healthy = true,
        pid = 9001L,
        message = "Host healthy"
    )

    override suspend fun metrics(): DaemonMetricsSnapshot = DaemonMetricsSnapshot(
        daemonId = "host-demo",
        state = DaemonLifecycleState.RUNNING,
        pid = 9001L,
        ipcConnected = true
    )

    override suspend fun logs(
        minimumLevel: DaemonLogLevel,
        searchQuery: String,
        limit: Int
    ): List<DaemonLogEntry> = logBufferProvider().filter(minimumLevel, searchQuery).takeLast(limit.coerceAtLeast(1))

    override suspend fun getConfig(): Map<String, Any?> = LinkedHashMap(configMap)

    override suspend fun updateConfig(values: Map<String, Any?>): Boolean {
        configMap.putAll(values)
        return true
    }

    override suspend fun triggerAction(actionId: String, payload: BinaryValue): Boolean =
        actionId == DaemonActionIds.RESTART

    override suspend fun shutdown(gracefulTimeoutMs: Long): Boolean {
        shutdownCalled = true
        return true
    }
}

@JestSuite
val daemonHostAndLaunchContractSuite: JestSuiteNode = jestSuite("DaemonHostAndLaunchContractTest") {

    it("DaemonLaunchContract round-trips args and env and rejects malformed inputs") {
        val contract = DaemonLaunchContract(
            endpointName = "caster-daemon",
            runtimeDir = "/tmp/caster-runtime",
            supervised = true,
            parentPid = 12345L
        )
        val args = contract.toArgs()
        val env = contract.toEnv()
        expect(args).toEqual(
            listOf(
                DaemonLaunchContract.ARG_ENDPOINT,
                "caster-daemon",
                DaemonLaunchContract.ARG_RUNTIME_DIR,
                "/tmp/caster-runtime",
                DaemonLaunchContract.ARG_PARENT_PID,
                "12345"
            )
        )
        expect(env).toEqual(mapOf(DaemonLaunchContract.ENV_SUPERVISED to "1"))

        val parsed = DaemonLaunchContract.parse(args, env)
        expect(parsed).toEqual(contract)

        val equalsForm = DaemonLaunchContract.parse(
            args = listOf(
                "--unrelated=1",
                "${DaemonLaunchContract.ARG_ENDPOINT}=ep-eq",
                "${DaemonLaunchContract.ARG_RUNTIME_DIR}=/var/run/ep",
                "${DaemonLaunchContract.ARG_PARENT_PID}=77"
            ),
            env = mapOf(DaemonLaunchContract.ENV_SUPERVISED to "true")
        )
        expect(equalsForm.endpointName).toBe("ep-eq")
        expect(equalsForm.runtimeDir).toBe("/var/run/ep")
        expect(equalsForm.parentPid).toEqual(77L)
        expect(equalsForm.supervised).toBe(true)

        val defaulted = DaemonLaunchContract.parse(emptyList(), emptyMap(), defaultEndpoint = "fallback-ep")
        expect(defaulted.endpointName).toBe("fallback-ep")
        expect(defaulted.supervised).toBe(false)

        fun expectMalformed(block: () -> Unit) {
            var caught: DaemonUnsupportedException? = null
            try {
                block()
            } catch (e: DaemonUnsupportedException) {
                caught = e
            }
            expect(caught).toBeNotNull()
        }

        expectMalformed { DaemonLaunchContract(endpointName = "   ").toArgs() }
        expectMalformed { DaemonLaunchContract(endpointName = "ok", parentPid = 0L).toArgs() }
        expectMalformed { DaemonLaunchContract.parse(emptyList(), emptyMap()) }
        expectMalformed { DaemonLaunchContract.parse(listOf(DaemonLaunchContract.ARG_ENDPOINT)) }
        expectMalformed { DaemonLaunchContract.parse(listOf("${DaemonLaunchContract.ARG_ENDPOINT}= ")) }
        expectMalformed { DaemonLaunchContract.parse(listOf(DaemonLaunchContract.ARG_RUNTIME_DIR, "")) }
        expectMalformed { DaemonLaunchContract.parse(listOf(DaemonLaunchContract.ARG_PARENT_PID, "abc")) }
        expectMalformed { DaemonLaunchContract.parse(listOf(DaemonLaunchContract.ARG_PARENT_PID, "-5")) }
        expectMalformed {
            DaemonLaunchContract.parse(
                args = emptyList(),
                env = mapOf(DaemonLaunchContract.ENV_SUPERVISED to "maybe"),
                defaultEndpoint = "ep"
            )
        }
    }

    it("DaemonExitCodes defines standard exit codes and descriptions") {
        expect(DaemonExitCodes.OK).toEqual(0)
        expect(DaemonExitCodes.CONFIG_ERROR).toEqual(64)
        expect(DaemonExitCodes.IPC_BIND_FAILED).toEqual(69)
        expect(DaemonExitCodes.CRASH).toEqual(70)
        expect(DaemonExitCodes.describe(DaemonExitCodes.OK).contains("OK")).toBe(true)
        expect(DaemonExitCodes.describe(DaemonExitCodes.IPC_BIND_FAILED).contains("69")).toBe(true)
    }

    it("DaemonHost starts IPC server, auto-publishes logBuffer entries, and stops cleanly on IPC shutdown", timeoutMs = 5_000L) {
        val bridge = DaemonIpcBridge.createInMemory()
        var hostRef: DaemonHost? = null
        val service = InMemoryHostDaemonService { hostRef!!.logBuffer }
        val host = DaemonHost(bridge = bridge, service = service)
        hostRef = host

        val publishedEvents = mutableListOf<DaemonIpcEvent>()
        bridge.onEvent { ev -> publishedEvents += ev }

        host.start(DaemonLaunchContract(endpointName = "host-ep", runtimeDir = ""))
        expect(host.isRunning).toBe(true)
        expect(bridge.connectClient("host-ep")).toBe(true)

        // Direct logBuffer.append auto-publishes EVENT_LOG
        host.logBuffer.append(DaemonLogLevel.INFO, "daemon", "auto-published boot message", 123L)
        expect(publishedEvents.any { it.eventName == DaemonIpcOp.EVENT_LOG }).toBe(true)

        val logs = bridge.getLogs()
        expect(logs.any { it.message == "auto-published boot message" }).toBe(true)

        val health = bridge.ping()
        expect(health.healthy).toBe(true)

        expect(bridge.shutdown()).toBe(true)
        expect(service.shutdownCalled).toBe(true)
        val exitCode = withTimeout(2_000L) { host.awaitShutdown() }
        expect(exitCode).toEqual(DaemonExitCodes.OK)

        host.stop()
        expect(host.isRunning).toBe(false)
        bridge.close()
    }

    it("DaemonHost.run maps config errors, bind failures, and IPC shutdown exit codes", timeoutMs = 5_000L) {
        val dummyService = InMemoryHostDaemonService { DaemonLogBuffer() }

        val configCode = DaemonHost.run(
            args = listOf(DaemonLaunchContract.ARG_PARENT_PID, "not-a-pid"),
            service = dummyService,
            defaultEndpoint = "ep",
            bridge = DaemonIpcBridge.createInMemory(),
            registerSignalHandlers = false
        )
        expect(configCode).toEqual(DaemonExitCodes.CONFIG_ERROR)

        val bindCode = DaemonHost.run(
            contract = DaemonLaunchContract(endpointName = "ep"),
            service = dummyService,
            bridge = DaemonIpcBridge(UnsupportedDaemonIpcTransport()),
            registerSignalHandlers = false
        )
        expect(bindCode).toEqual(DaemonExitCodes.IPC_BIND_FAILED)

        val bridge = DaemonIpcBridge.createInMemory()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val serverReady = CompletableDeferred<Unit>()
            bridge.onEvent { ev ->
                if (ev.eventName == DaemonIpcOp.EVENT_STATE && !serverReady.isCompleted) {
                    serverReady.complete(Unit)
                }
            }
            val runDeferred = scope.async {
                DaemonHost.run(
                    args = listOf(DaemonLaunchContract.ARG_ENDPOINT, "run-ep"),
                    service = dummyService,
                    bridge = bridge,
                    registerSignalHandlers = false
                )
            }
            withTimeout(2_000L) { serverReady.await() }
            expect(bridge.connectClient("run-ep")).toBe(true)
            expect(bridge.shutdown()).toBe(true)
            val exitCode = withTimeout(2_000L) { runDeferred.await() }
            expect(exitCode).toEqual(DaemonExitCodes.OK)
        } finally {
            bridge.close()
            scope.cancel()
        }
    }

    it("DaemonHost.run retains exception class, message, and stack trace diagnostics in logBuffer and stderr on bind/startup failures", timeoutMs = 5_000L) {
        val dummyService = InMemoryHostDaemonService { DaemonLogBuffer() }

        val unsupportedLogs = DaemonLogBuffer()
        val unsupportedStderr = mutableListOf<String>()
        val unsupportedCode = DaemonHost.run(
            contract = DaemonLaunchContract(endpointName = "unsupported-ep"),
            service = dummyService,
            bridge = DaemonIpcBridge(UnsupportedDaemonIpcTransport()),
            registerSignalHandlers = false,
            logBuffer = unsupportedLogs,
            stderrWriter = { unsupportedStderr += it }
        )
        expect(unsupportedCode).toEqual(DaemonExitCodes.IPC_BIND_FAILED)
        val unsupportedErrors = unsupportedLogs.filter(minimumLevel = DaemonLogLevel.ERROR)
        expect(unsupportedErrors.size).toEqual(1)
        expect(unsupportedErrors[0].message.contains("DaemonUnsupportedException")).toBe(true)
        expect(unsupportedErrors[0].message.contains("unsupported-ep")).toBe(true)
        expect(unsupportedStderr.size).toEqual(1)
        expect(unsupportedStderr[0].contains("DaemonUnsupportedException")).toBe(true)

        val throwingTransport = object : DaemonIpcTransport {
            override val isSupported: Boolean = true
            override val isServerRunning: Boolean = false
            override val isClientConnected: Boolean = false
            override val resolvedEndpoint: String? = null
            override fun startServer(
                endpointName: String,
                runtimeDir: String,
                requestHandler: suspend (DaemonIpcRequest) -> DaemonIpcResponse
            ): Boolean = throw IllegalStateException("pipe bind exploded")
            override fun stopServer() {}
            override fun connectClient(endpointName: String, runtimeDir: String, timeoutMs: Int): Boolean = false
            override fun disconnectClient() {}
            override suspend fun sendRequest(request: DaemonIpcRequest, timeoutMs: Long): DaemonIpcResponse =
                DaemonIpcResponse.error(request.id, "unused")
            override fun publishEvent(event: DaemonIpcEvent): Boolean = false
            override fun onEvent(listener: (DaemonIpcEvent) -> Unit): () -> Unit = {}
        }

        val throwLogs = DaemonLogBuffer()
        val throwStderr = mutableListOf<String>()
        val throwCode = DaemonHost.run(
            contract = DaemonLaunchContract(endpointName = "throwing-ep"),
            service = dummyService,
            bridge = DaemonIpcBridge(throwingTransport),
            registerSignalHandlers = false,
            logBuffer = throwLogs,
            stderrWriter = { throwStderr += it }
        )
        expect(throwCode).toEqual(DaemonExitCodes.IPC_BIND_FAILED)
        val throwErrors = throwLogs.filter(minimumLevel = DaemonLogLevel.ERROR)
        expect(throwErrors.size).toEqual(1)
        expect(throwErrors[0].message.contains("IllegalStateException")).toBe(true)
        expect(throwErrors[0].message.contains("pipe bind exploded")).toBe(true)
        expect(throwErrors[0].message.contains("throwing-ep")).toBe(true)
        expect(throwStderr.size).toEqual(1)
        expect(throwStderr[0].contains("IllegalStateException")).toBe(true)
        expect(throwStderr[0].contains("pipe bind exploded")).toBe(true)

        val crashBridge = DaemonIpcBridge.createInMemory()
        val crashLogs = DaemonLogBuffer()
        val crashStderr = mutableListOf<String>()
        try {
            val host = DaemonHost(
                bridge = crashBridge,
                service = dummyService,
                logBuffer = crashLogs,
                stderrWriter = { crashStderr += it }
            )
            val crashCode = host.run(
                contract = DaemonLaunchContract(endpointName = "crash-ep"),
                registerSignalHandlers = false
            ) {
                throw IllegalArgumentException("unexpected startup crash")
            }
            expect(crashCode).toEqual(DaemonExitCodes.CRASH)
            val crashErrors = crashLogs.filter(minimumLevel = DaemonLogLevel.ERROR)
            expect(crashErrors.size).toEqual(1)
            expect(crashErrors[0].message.contains("IllegalArgumentException")).toBe(true)
            expect(crashErrors[0].message.contains("unexpected startup crash")).toBe(true)
            expect(crashStderr.size).toEqual(1)
            expect(crashStderr[0].contains("IllegalArgumentException")).toBe(true)
        } finally {
            crashBridge.close()
        }

        val defaultStderrLogs = DaemonLogBuffer()
        val defaultStderrCode = DaemonHost.run(
            contract = DaemonLaunchContract(endpointName = "default-stderr-ep"),
            service = dummyService,
            bridge = DaemonIpcBridge(throwingTransport),
            registerSignalHandlers = false,
            logBuffer = defaultStderrLogs
        )
        expect(defaultStderrCode).toEqual(DaemonExitCodes.IPC_BIND_FAILED)
        expect(defaultStderrLogs.filter(minimumLevel = DaemonLogLevel.ERROR).size).toEqual(1)

        var cancellationPropagated = false
        try {
            DaemonHost.run(
                contract = DaemonLaunchContract(endpointName = "cancel-stderr-ep"),
                service = dummyService,
                bridge = DaemonIpcBridge(throwingTransport),
                registerSignalHandlers = false,
                stderrWriter = { throw CancellationException("cancelled stderr diagnostic") }
            )
        } catch (_: CancellationException) {
            cancellationPropagated = true
        }
        expect(cancellationPropagated).toBe(true)
    }

    it("DaemonHost captures NullLogger logs (including early capture and Throwable stack traces), streams EVENT_LOG, serves fallback GET_LOGS, and detaches on stop", timeoutMs = 5_000L) {
        NullLogger.reset()
        NullLogger.active = SilentLoggerBackend()
        NullLogger.setMinLevel(LoggerLevel.INFORMATION)

        val earlyCapture = DaemonHost.installEarlyLogCapture(capacity = 50, minLevel = LoggerLevel.DEBUGGING)
        NullLogger("cyan:Boot").debug("early boot probe")

        val bridge = DaemonIpcBridge.createInMemory()
        // Service intentionally uses default DaemonIpcService.logs() returning emptyList() to verify host logBuffer fallback
        val fallbackService = object : DaemonIpcService {
            override suspend fun health(): DaemonHealthSnapshot = DaemonHealthSnapshot(
                state = DaemonLifecycleState.RUNNING,
                healthy = true
            )
            override suspend fun metrics(): DaemonMetricsSnapshot = DaemonMetricsSnapshot(
                daemonId = "fallback-logs-daemon",
                state = DaemonLifecycleState.RUNNING
            )
            override suspend fun getConfig(): Map<String, Any?> = emptyMap()
            override suspend fun updateConfig(values: Map<String, Any?>): Boolean = true
            override suspend fun triggerAction(actionId: String, payload: BinaryValue): Boolean = false
            override suspend fun shutdown(gracefulTimeoutMs: Long): Boolean = true
        }

        val host = DaemonHost(
            bridge = bridge,
            service = fallbackService,
            earlyCapture = earlyCapture
        )

        try {
            val streamedLogs = mutableListOf<DaemonLogEntry>()
            bridge.onEvent { ev ->
                if (ev.eventName == DaemonIpcOp.EVENT_LOG) {
                    DaemonIpcBridge.decodeLogEntry(ev.payload)?.let { streamedLogs += it }
                }
            }

            host.start(DaemonLaunchContract(endpointName = "nulllogger-relay-ep", runtimeDir = ""))
            expect(bridge.connectClient("nulllogger-relay-ep")).toBe(true)

            NullLogger("green:Sync", "Worker").info("sync online")
            NullLogger("Sync").error("failure:", IllegalStateException("socket reset"))

            expect(streamedLogs.any { it.message == "sync online" && it.scopes == listOf("Sync", "Worker") }).toBe(true)
            val errEntry = streamedLogs.firstOrNull { it.level == DaemonLogLevel.ERROR }
            expect(errEntry).toBeNotNull()
            expect(errEntry!!.message).toContain("socket reset")
            expect(errEntry.message).toContain("IllegalStateException")

            val allLogs = bridge.getLogs()
            expect(allLogs.any { it.message == "early boot probe" && it.scopes == listOf("Boot") }).toBe(true)

            val afterFirst = bridge.getLogs(afterSequence = 1L, scopeQuery = "worker")
            expect(afterFirst.size).toEqual(1)
            expect(afterFirst[0].message).toBe("sync online")
            expect(afterFirst[0].rawScopes).toEqual(listOf("green:Sync", "Worker"))
            expect(afterFirst[0].loggerLevel).toBe(LoggerLevel.INFORMATION.name)

            val sizeBeforeStop = host.logBuffer.size
            host.stop()
            NullLogger("Sync").error("after stop should not be captured")
            expect(host.logBuffer.size).toEqual(sizeBeforeStop)
        } finally {
            host.stop()
            bridge.close()
            NullLogger.reset()
        }
    }
}
