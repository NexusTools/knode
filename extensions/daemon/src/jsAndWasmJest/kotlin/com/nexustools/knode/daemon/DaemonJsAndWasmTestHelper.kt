package com.nexustools.knode.daemon

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeProcess

internal suspend fun verifyDaemonJsOrWasmTarget(
    isNodeJs: Boolean,
    installRuntime: () -> Unit
) {
    installRuntime()

    if (!isNodeJs) {
        expect(PlatformDaemonIpcTransportFactory.isSupported).toBe(false)
        val transport = PlatformDaemonIpcTransportFactory.createTransport()
        expect(transport.isSupported).toBe(false)

        var caughtHost = false
        val host = DaemonHost(
            bridge = DaemonIpcBridge(transport),
            service = object : DaemonIpcService {
                override suspend fun health() = DaemonHealthSnapshot()
                override suspend fun metrics() = DaemonMetricsSnapshot()
                override suspend fun logs(minimumLevel: DaemonLogLevel, searchQuery: String, limit: Int) = emptyList<DaemonLogEntry>()
                override suspend fun getConfig() = emptyMap<String, Any?>()
                override suspend fun updateConfig(values: Map<String, Any?>) = false
                override suspend fun triggerAction(actionId: String, payload: BinaryValue) = false
                override suspend fun shutdown(gracefulTimeoutMs: Long) = false
            }
        )
        try {
            host.start(DaemonLaunchContract(endpointName = "web-unsupported"))
        } catch (_: DaemonUnsupportedException) {
            caughtHost = true
        }
        expect(caughtHost).toBe(true)
        return
    }

    expect(PlatformDaemonIpcTransportFactory.isSupported).toBe(true)

    val runtimeDir = KNodePath.join(KNodeOs.tmpdir(), "knode-daemon-js-${KNodeProcess.pid}")
    val endpoint = "knode-daemon-js-test-${KNodeProcess.pid}"

    val serverBridge = DaemonIpcBridge(PlatformDaemonIpcTransportFactory.createTransport())
    val clientBridge = DaemonIpcBridge(PlatformDaemonIpcTransportFactory.createTransport())
    val configMap = linkedMapOf<String, Any?>("workerCount" to 1)
    val logBuffer = DaemonLogBuffer(50).apply {
        append(DaemonLogLevel.INFO, "js-test", "nodejs daemon ipc ready", 10L)
    }
    val service = object : DaemonIpcService {
        override suspend fun health() = DaemonHealthSnapshot(state = DaemonLifecycleState.RUNNING, healthy = true)
        override suspend fun metrics() = DaemonMetricsSnapshot(daemonId = "js-daemon", state = DaemonLifecycleState.RUNNING)
        override suspend fun logs(minimumLevel: DaemonLogLevel, searchQuery: String, limit: Int) =
            logBuffer.filter(minimumLevel, searchQuery).takeLast(limit)
        override suspend fun getConfig() = LinkedHashMap(configMap)
        override suspend fun updateConfig(values: Map<String, Any?>): Boolean {
            configMap.putAll(values)
            return true
        }
        override suspend fun triggerAction(actionId: String, payload: BinaryValue) = false
        override suspend fun shutdown(gracefulTimeoutMs: Long) = true
    }
    serverBridge.serve(service)

    try {
        expect(serverBridge.startServerAsync(endpoint, runtimeDir)).toBe(true)
        expect(clientBridge.connectClientAsync(endpoint, runtimeDir, timeoutMs = 4_000)).toBe(true)

        val status = clientBridge.getStatus(timeoutMs = 3_000L)
        expect(status.daemonId).toBe("js-daemon")
        expect(clientBridge.updateConfig(mapOf("workerCount" to 4), timeoutMs = 3_000L)).toBe(true)
        expect((configMap["workerCount"] as? Number)?.toInt()).toEqual(4)
    } finally {
        clientBridge.close()
        serverBridge.close()
    }
}
