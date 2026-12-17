package com.nexustools.knode.daemon

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

private class SystemTestDaemonService(
    private val logBuffer: DaemonLogBuffer = DaemonLogBuffer(200)
) : DaemonIpcService {
    val settings = linkedMapOf<String, Any?>("port" to 8080)
    var observedAction: String? = null
    var observedForce: String? = null
    var shutdownInvoked = false

    fun seedLog(message: String) {
        logBuffer.append(DaemonLogLevel.INFO, source = "ipc-test", message = message, timestampMs = 100L)
    }

    override suspend fun health(): DaemonHealthSnapshot = DaemonHealthSnapshot(
        state = DaemonLifecycleState.RUNNING,
        healthy = true,
        pid = KNodeProcess.pid.toLong(),
        message = "System test healthy"
    )

    override suspend fun metrics(): DaemonMetricsSnapshot = DaemonMetricsSnapshot(
        daemonId = "sys-daemon",
        state = DaemonLifecycleState.RUNNING,
        pid = KNodeProcess.pid.toLong(),
        ipcConnected = true
    )

    override suspend fun logs(
        minimumLevel: DaemonLogLevel,
        searchQuery: String,
        limit: Int
    ): List<DaemonLogEntry> = logBuffer.filter(minimumLevel, searchQuery).takeLast(limit.coerceAtLeast(1))

    override suspend fun getConfig(): Map<String, Any?> = LinkedHashMap(settings)

    override suspend fun updateConfig(values: Map<String, Any?>): Boolean {
        settings.putAll(values)
        return true
    }

    override suspend fun triggerAction(actionId: String, payload: BinaryValue): Boolean {
        if (actionId != "custom-refresh") return false
        observedAction = actionId
        observedForce = payload["force"]?.asString()
        return true
    }

    override suspend fun shutdown(gracefulTimeoutMs: Long): Boolean {
        shutdownInvoked = true
        return true
    }
}

@JestSuite
val daemonSystemIpcAndHostSuite: JestSuiteNode = jestSuite("DaemonSystemIpcAndHostTest") {

    it("KNodeDaemonIpcTransport exchanges typed RPC requests and events over local knode ipc", timeoutMs = 10_000L) {
        val plat = KNodeOs.platform().trim().lowercase()
        if (plat == "ios" || plat == "android") {
            expect(PlatformDaemonIpcTransportFactory.isSupported).toBe(false)
            return@it
        }

        val runtimeDir = KNodePath.join(
            KNodeOs.tmpdir(),
            "knode-daemon-ipc-${KNodeProcess.pid}"
        )
        val endpoint = "knode-daemon-sys-test-${KNodeProcess.pid}"

        val serverBridge = DaemonIpcBridge(PlatformDaemonIpcTransportFactory.createTransport())
        val clientBridge = DaemonIpcBridge(PlatformDaemonIpcTransportFactory.createTransport())
        val service = SystemTestDaemonService()
        service.seedLog("system ipc boot log")

        try {
            expect(serverBridge.isSupported).toBe(true)
            serverBridge.serve(service)

            expect(serverBridge.startServer(endpoint, runtimeDir)).toBe(true)
            expect(clientBridge.connectClient(endpoint, runtimeDir)).toBe(true)

            val healthSnap = clientBridge.ping(timeoutMs = 3_000L)
            expect(healthSnap.state).toEqual(DaemonLifecycleState.RUNNING)
            expect(healthSnap.healthy).toBe(true)

            val metricsSnap = clientBridge.getStatus(timeoutMs = 3_000L)
            expect(metricsSnap.daemonId).toBe("sys-daemon")
            expect(metricsSnap.state).toEqual(DaemonLifecycleState.RUNNING)

            val logs = clientBridge.getLogs(minimumLevel = DaemonLogLevel.INFO, timeoutMs = 3_000L)
            expect(logs.any { it.message == "system ipc boot log" }).toBe(true)

            val updated = clientBridge.updateConfig(mapOf("port" to 9091), timeoutMs = 3_000L)
            expect(updated).toBe(true)
            expect((service.settings["port"] as? Number)?.toInt()).toEqual(9091)

            val actionOk = clientBridge.triggerAction(
                actionId = "custom-refresh",
                args = mapOf("force" to "true"),
                timeoutMs = 3_000L
            )
            expect(actionOk).toBe(true)
            expect(service.observedAction).toBe("custom-refresh")
            expect(service.observedForce).toBe("true")
        } finally {
            clientBridge.close()
            serverBridge.close()
            if (KNodeFs.existsSync(runtimeDir)) {
                KNodeFs.rmSync(runtimeDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }
    }

    it("DaemonHost writes atomic pid/status metadata, auto-publishes logs, and cleans up on shutdown over KNodeDaemonIpcTransport", timeoutMs = 10_000L) {
        val plat = KNodeOs.platform().trim().lowercase()
        if (plat == "ios" || plat == "android") {
            expect(PlatformDaemonIpcTransportFactory.isSupported).toBe(false)
            return@it
        }

        val runtimeDir = KNodePath.join(
            KNodeOs.tmpdir(),
            "knode-daemon-host-${KNodeProcess.pid}"
        )
        val endpoint = "knode-daemon-host-test-${KNodeProcess.pid}"
        val contract = DaemonLaunchContract(
            endpointName = endpoint,
            runtimeDir = runtimeDir,
            supervised = true,
            parentPid = 101L
        )

        val serverBridge = DaemonIpcBridge(PlatformDaemonIpcTransportFactory.createTransport())
        val clientBridge = DaemonIpcBridge(PlatformDaemonIpcTransportFactory.createTransport())
        lateinit var host: DaemonHost
        val service = object : DaemonIpcService {
            override suspend fun health(): DaemonHealthSnapshot = DaemonHealthSnapshot(
                state = DaemonLifecycleState.RUNNING,
                healthy = true,
                pid = KNodeProcess.pid.toLong()
            )
            override suspend fun metrics(): DaemonMetricsSnapshot = DaemonMetricsSnapshot(
                daemonId = "sys-host",
                state = DaemonLifecycleState.RUNNING,
                pid = KNodeProcess.pid.toLong()
            )
            override suspend fun logs(
                minimumLevel: DaemonLogLevel,
                searchQuery: String,
                limit: Int
            ): List<DaemonLogEntry> = host.logBuffer.filter(minimumLevel, searchQuery).takeLast(limit.coerceAtLeast(1))
            override suspend fun getConfig(): Map<String, Any?> = mapOf("env" to "test")
            override suspend fun updateConfig(values: Map<String, Any?>): Boolean = true
            override suspend fun triggerAction(actionId: String, payload: BinaryValue): Boolean = false
            override suspend fun shutdown(gracefulTimeoutMs: Long): Boolean = true
        }
        host = DaemonHost(bridge = serverBridge, service = service)

        try {
            host.start(contract)
            val pidPath = KNodePath.join(runtimeDir, "daemon.pid")
            val statusPath = KNodePath.join(runtimeDir, "daemon.status.json")
            expect(KNodeFs.existsSync(pidPath)).toBe(true)
            expect(KNodeFs.existsSync(statusPath)).toBe(true)
            expect(KNodeFs.readTextFileSync(pidPath).trim()).toBe(KNodeProcess.pid.toString())
            val runningStatus = KNodeFs.readTextFileSync(statusPath)
            expect(runningStatus.contains("\"state\":\"RUNNING\"")).toBe(true)
            expect(runningStatus.contains("\"supervised\":true")).toBe(true)

            val receivedLog = CompletableDeferred<DaemonLogEntry>()
            val unsub = clientBridge.onEvent { ev ->
                if (ev.eventName == DaemonIpcOp.EVENT_LOG && !receivedLog.isCompleted) {
                    DaemonIpcBridge.decodeLogEntry(ev.payload)?.let { receivedLog.complete(it) }
                }
            }
            expect(clientBridge.connectClient(endpoint, runtimeDir)).toBe(true)
            val pingHealth = clientBridge.ping(timeoutMs = 3_000L)
            expect(pingHealth.healthy).toBe(true)
            host.logBuffer.append(DaemonLogLevel.WARN, "sys-host", "live sys log", 200L)
            val logEvent = withTimeout(3_000L) { receivedLog.await() }
            expect(logEvent.message).toBe("live sys log")
            unsub()

            expect(clientBridge.shutdown()).toBe(true)
            val exitCode = withTimeout(3_000L) { host.awaitShutdown() }
            expect(exitCode).toEqual(DaemonExitCodes.OK)

            host.stop()
            expect(KNodeFs.existsSync(pidPath)).toBe(false)
            expect(KNodeFs.readTextFileSync(statusPath).contains("\"state\":\"STOPPED\"")).toBe(true)
        } finally {
            clientBridge.close()
            host.stop()
            serverBridge.close()
            if (KNodeFs.existsSync(runtimeDir)) {
                KNodeFs.rmSync(runtimeDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }
    }

    it("covers KNodeDaemonIpcTransport edge errors and PlatformDaemonHostMetadataSupport escaping", timeoutMs = 10_000L) {
        val plat = KNodeOs.platform().trim().lowercase()
        val transport = KNodeDaemonIpcTransport()
        expect(transport.publishEvent(DaemonIpcEvent("ev"))).toBe(false)
        expect(transport.sendRequest(DaemonIpcRequest(1L, DaemonIpcOp.PING)).ok).toBe(false)
        transport.onResponseFlushed { _, _ -> }.invoke()

        if (plat != "ios" && plat != "android") {
            val suffix = "${KNodeProcess.pid}-meta"
            val runtimeDir = KNodePath.join(KNodeOs.tmpdir(), "knode-daemon-meta-$suffix")
            try {
                val escapedContract = DaemonLaunchContract(
                    endpointName = "ep\"\\line\n\r\t",
                    runtimeDir = runtimeDir,
                    supervised = true,
                    parentPid = 42L
                )
                PlatformDaemonHostMetadataSupport.writeMetadata(escapedContract, "resolved\\ep", DaemonLifecycleState.RUNNING)
                val statusJson = KNodeFs.readTextFileSync(KNodePath.join(runtimeDir, "daemon.status.json"))
                expect(statusJson.contains("\\\"")).toBe(true)
                expect(statusJson.contains("\\\\")).toBe(true)
                expect(statusJson.contains("\\n")).toBe(true)
                expect(statusJson.contains("\\r")).toBe(true)
                expect(statusJson.contains("\\t")).toBe(true)
                PlatformDaemonHostMetadataSupport.clearMetadata(escapedContract)
                expect(KNodeFs.existsSync(KNodePath.join(runtimeDir, "daemon.pid"))).toBe(false)
            } finally {
                KNodeFs.rmSync(runtimeDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }
        transport.close()
    }

    it("covers KNodeDaemonIpcTransport Unix socket path, timeouts, server errors, and default runtimeDir", timeoutMs = 10_000L) {
        val plat = KNodeOs.platform().trim().lowercase()
        if (plat != "win32" && plat != "windows" && plat != "ios" && plat != "android") {
            val channel = "kd-${KNodeProcess.pid}"
            val runDir = "/tmp/kd-ipc-${KNodeProcess.pid}"
            val server = KNodeDaemonIpcTransport()
            val client = KNodeDaemonIpcTransport()
            var boundSockPath: String? = null
            try {
                expect(client.isClientConnected).toBe(false)
                expect(client.connectClientAsync("/tmp/kd-missing-${KNodeProcess.pid}.sock", timeoutMs = 150)).toBe(false)

                expect(
                    server.startServerAsync(channel, runtimeDir = runDir) { req ->
                        when (req.op) {
                            "throw" -> throw IllegalStateException("ipc-server-boom")
                            "slow" -> {
                                delay(250)
                                DaemonIpcResponse.ok(req.id)
                            }
                            else -> DaemonIpcResponse.ok(req.id, BinaryValue.ofString("ok"))
                        }
                    }
                ).toBe(true)
                expect(server.isServerRunning).toBe(true)
                boundSockPath = server.resolvedEndpoint
                expect(boundSockPath).toBeNotNull()
                expect(boundSockPath!!.startsWith("$runDir/") && boundSockPath!!.endsWith(".sock")).toBe(true)

                expect(client.connectClientAsync(boundSockPath!!, timeoutMs = 1_500)).toBe(true)
                expect(client.isClientConnected).toBe(true)

                val okResp = client.sendRequest(DaemonIpcRequest(1L, "ping"), timeoutMs = 2_000L)
                expect(okResp.ok).toBe(true)
                expect(okResp.payload.asString()).toBe("ok")

                val errResp = client.sendRequest(DaemonIpcRequest(2L, "throw"), timeoutMs = 2_000L)
                expect(errResp.ok).toBe(false)
                expect(errResp.error).toContain("ipc-server-boom")

                val timeoutResp = client.sendRequest(DaemonIpcRequest(3L, "slow"), timeoutMs = 50L)
                expect(timeoutResp.ok).toBe(false)

                client.disconnectClient()
                expect(client.isClientConnected).toBe(false)
            } finally {
                client.close()
                server.close()
                boundSockPath?.let { KNodeFs.rmSync(it, KNodeFsRmOptions(force = true)) }
                KNodeFs.rmSync(runDir, KNodeFsRmOptions(recursive = true, force = true))
            }

            // Short defaultRuntimeDir fallback when runtimeDir is blank
            if (KNodeOs.tmpdir().length < 60) {
                val ep = "kd${KNodeProcess.pid % 10000}"
                val expectedDir = KNodePath.join(KNodeOs.tmpdir(), "knode-daemon-$ep")
                val s = KNodeDaemonIpcTransport()
                val c = KNodeDaemonIpcTransport()
                try {
                    expect(s.startServerAsync(ep) { DaemonIpcResponse.ok(it.id) }).toBe(true)
                    expect(c.connectClientAsync(ep, timeoutMs = 1_500)).toBe(true)
                    expect(c.sendRequest(DaemonIpcRequest(1L, DaemonIpcOp.PING), timeoutMs = 2_000L).ok).toBe(true)
                } finally {
                    c.close()
                    s.close()
                    if (KNodeFs.existsSync(expectedDir)) {
                        KNodeFs.rmSync(expectedDir, KNodeFsRmOptions(recursive = true, force = true))
                    }
                }
            }
        }
    }
}
