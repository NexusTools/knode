package com.nexustools.knode.web

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.api.KNodeChildProcessModule
import com.nexustools.knode.api.KNodeClusterModule
import com.nexustools.knode.api.KNodeClusterWorker
import com.nexustools.knode.api.KNodeDgramModule
import com.nexustools.knode.api.KNodeDgramSocket
import com.nexustools.knode.api.KNodeDnsModule
import com.nexustools.knode.api.KNodeHttp2ClientSession
import com.nexustools.knode.api.KNodeHttp2Module
import com.nexustools.knode.api.KNodeHttp2Server
import com.nexustools.knode.api.KNodeHttp2ServerStream
import com.nexustools.knode.api.KNodeInspectorModule
import com.nexustools.knode.api.KNodeInspectorSession
import com.nexustools.knode.api.KNodeModuleModule
import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.api.KNodeReadlineInterface
import com.nexustools.knode.api.KNodeReadlineModule
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.api.KNodeTlsSecureContext
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.api.KNodeTtyModule
import com.nexustools.knode.api.KNodeTtyReadStream
import com.nexustools.knode.api.KNodeTtyWriteStream
import com.nexustools.knode.api.KNodeV8Module
import com.nexustools.knode.api.KNodeVmContext
import com.nexustools.knode.api.KNodeVmModule
import com.nexustools.knode.api.KNodeVmScript
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeClusterSettings
import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsMxRecord
import com.nexustools.knode.model.KNodeDnsRecordWithTtl
import com.nexustools.knode.model.KNodeDnsServiceInfo
import com.nexustools.knode.model.KNodeDnsSoaRecord
import com.nexustools.knode.model.KNodeDnsSrvRecord
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeExecResult
import com.nexustools.knode.model.KNodeHttp2ServerOptions
import com.nexustools.knode.model.KNodeHttp2SessionOptions
import com.nexustools.knode.model.KNodeModuleHooks
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetServerOptions
import com.nexustools.knode.model.KNodeReadlineOptions
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.model.KNodeSpawnSyncResult
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.model.KNodeV8HeapSpaceStatistics
import com.nexustools.knode.model.KNodeV8HeapStatistics
import com.nexustools.knode.model.KNodeVmScriptOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Honest capability guards for Node.js built-in modules whose underlying OS primitives
 * (raw TCP/UDP/TLS sockets, child processes, cluster workers, raw DNS, V8/inspector, dynamic CJS require)
 * do not exist in Web browser sandboxes.
 */
object WebUnsupportedCapabilityModules {
    val net: KNodeNetModule = object : KNodeNetModule {
        override fun createServer(
            options: KNodeNetServerOptions,
            connectionListener: ((KNodeNetSocket) -> Unit)?
        ): KNodeNetServer = throw KNodeUnsupportedCapabilityException(
            "node:net.createServer() requires raw TCP/IPC sockets which are unavailable in browsers"
        )

        override fun connect(
            options: KNodeNetConnectOptions,
            connectionListener: (() -> Unit)?
        ): KNodeNetSocket = throw KNodeUnsupportedCapabilityException(
            "node:net.connect() requires raw TCP/IPC sockets which are unavailable in browsers"
        )

        override fun connect(
            port: Int,
            host: String,
            connectionListener: (() -> Unit)?
        ): KNodeNetSocket = throw KNodeUnsupportedCapabilityException(
            "node:net.connect() requires raw TCP/IPC sockets which are unavailable in browsers"
        )

        override fun isIP(input: String): Int = when {
            isIPv4(input) -> 4
            isIPv6(input) -> 6
            else -> 0
        }

        override fun isIPv4(input: String): Boolean {
            val parts = input.split('.')
            if (parts.size != 4) return false
            for (part in parts) {
                if (part.isEmpty() || (part.length > 1 && part.startsWith('0'))) return false
                val num = part.toIntOrNull() ?: return false
                if (num !in 0..255) return false
            }
            return true
        }

        override fun isIPv6(input: String): Boolean {
            if (!input.contains(':')) return false
            val zoneStripped = input.substringBefore('%')
            val doubleColonParts = zoneStripped.split("::")
            if (doubleColonParts.size > 2) return false
            val hasCompression = doubleColonParts.size == 2
            fun validGroups(section: String): Pair<Int, Boolean> {
                if (section.isEmpty()) return 0 to true
                val groups = section.split(':')
                var count = 0
                for (i in groups.indices) {
                    val g = groups[i]
                    if (g.isEmpty()) return 0 to false
                    if (g.contains('.')) {
                        if (i != groups.lastIndex || !isIPv4(g)) return 0 to false
                        count += 2
                    } else {
                        if (g.length > 4 || g.toIntOrNull(16) == null) return 0 to false
                        count += 1
                    }
                }
                return count to true
            }
            val (leftCount, leftOk) = validGroups(doubleColonParts[0])
            if (!leftOk) return false
            return if (hasCompression) {
                val (rightCount, rightOk) = validGroups(doubleColonParts[1])
                rightOk && (leftCount + rightCount) < 8
            } else {
                leftCount == 8
            }
        }
    }

    val tls: KNodeTlsModule = object : KNodeTlsModule {
        private fun fail(op: String): Nothing = throw KNodeUnsupportedCapabilityException(
            "node:tls.$op() requires raw TLS sockets unavailable in browser sandboxes; use WebFetchModule over HTTPS"
        )

        override fun createServer(
            options: KNodeTlsOptions,
            secureConnectionListener: ((KNodeTlsSocket) -> Unit)?
        ): KNodeNetServer = fail("createServer")

        override fun connect(
            options: KNodeTlsConnectOptions,
            secureConnectListener: (() -> Unit)?
        ): KNodeTlsSocket = fail("connect")

        override fun createSecureContext(options: KNodeTlsOptions): KNodeTlsSecureContext =
            fail("createSecureContext")

        override fun getCiphers(): List<String> = fail("getCiphers")
    }

    val dgram: KNodeDgramModule = object : KNodeDgramModule {
        override fun createSocket(type: KNodeDgramSocketType, options: KNodeDgramOptions): KNodeDgramSocket =
            throw KNodeUnsupportedCapabilityException(
                "node:dgram.createSocket() requires raw UDP sockets unavailable in browser sandboxes"
            )
    }

    val dns: KNodeDnsModule = object : KNodeDnsModule {
        private fun fail(op: String): Nothing = throw KNodeUnsupportedCapabilityException(
            "node:dns.$op() requires raw OS DNS queries unavailable in browser sandboxes"
        )

        override fun lookup(hostname: String, options: KNodeDnsLookupOptions): KNodePromise<List<KNodeDnsLookupAddress>> =
            fail("lookup")

        override fun lookupService(address: String, port: Int): KNodePromise<KNodeDnsServiceInfo> =
            fail("lookupService")

        override fun resolve(hostname: String, rrtype: String): KNodePromise<List<Any>> = fail("resolve")
        override fun resolve4(hostname: String, ttl: Boolean): KNodePromise<List<KNodeDnsRecordWithTtl>> = fail("resolve4")
        override fun resolve6(hostname: String, ttl: Boolean): KNodePromise<List<KNodeDnsRecordWithTtl>> = fail("resolve6")
        override fun resolveMx(hostname: String): KNodePromise<List<KNodeDnsMxRecord>> = fail("resolveMx")
        override fun resolveTxt(hostname: String): KNodePromise<List<List<String>>> = fail("resolveTxt")
        override fun resolveSrv(hostname: String): KNodePromise<List<KNodeDnsSrvRecord>> = fail("resolveSrv")
        override fun resolveCname(hostname: String): KNodePromise<List<String>> = fail("resolveCname")
        override fun resolveNs(hostname: String): KNodePromise<List<String>> = fail("resolveNs")
        override fun resolvePtr(hostname: String): KNodePromise<List<String>> = fail("resolvePtr")
        override fun resolveSoa(hostname: String): KNodePromise<KNodeDnsSoaRecord> = fail("resolveSoa")
        override fun reverse(ip: String): KNodePromise<List<String>> = fail("reverse")
        override fun getServers(): List<String> = fail("getServers")
        override fun setServers(servers: List<String>) = fail("setServers")
    }

    val http2: KNodeHttp2Module = object : KNodeHttp2Module {
        private fun fail(op: String): Nothing = throw KNodeUnsupportedCapabilityException(
            "node:http2.$op() requires raw HTTP/2 frame sessions unavailable in browsers; use WebFetchModule"
        )

        override fun connect(
            authority: String,
            options: KNodeHttp2SessionOptions,
            listener: ((KNodeHttp2ClientSession) -> Unit)?
        ): KNodeHttp2ClientSession = fail("connect")

        override fun createServer(
            options: KNodeHttp2ServerOptions,
            onRequestHandler: ((KNodeHttp2ServerStream, Map<String, String>) -> Unit)?
        ): KNodeHttp2Server = fail("createServer")

        override fun createSecureServer(
            options: KNodeHttp2ServerOptions,
            onRequestHandler: ((KNodeHttp2ServerStream, Map<String, String>) -> Unit)?
        ): KNodeHttp2Server = fail("createSecureServer")
    }

    val tty: KNodeTtyModule = object : KNodeTtyModule {
        override fun isatty(fd: Int): Boolean = false

        override fun createReadStream(fd: Int): KNodeTtyReadStream =
            throw KNodeUnsupportedCapabilityException(
                "node:tty.createReadStream() is unavailable in browser sandboxes"
            )

        override fun createWriteStream(fd: Int): KNodeTtyWriteStream =
            throw KNodeUnsupportedCapabilityException(
                "node:tty.createWriteStream() is unavailable in browser sandboxes"
            )
    }

    val childProcess: KNodeChildProcessModule = object : KNodeChildProcessModule {
        private fun fail(op: String): Nothing = throw KNodeUnsupportedCapabilityException(
            "node:child_process.$op() cannot spawn OS subprocesses in browser sandboxes; use WebWorkerThreadsModule"
        )

        override fun spawn(command: String, args: List<String>, options: KNodeSpawnOptions): KNodeChildProcess =
            fail("spawn")

        override fun exec(command: String, options: KNodeExecOptions): KNodePromise<KNodeExecResult> =
            fail("exec")

        override fun execFile(file: String, args: List<String>, options: KNodeExecOptions): KNodePromise<KNodeExecResult> =
            fail("execFile")

        override fun spawnSync(command: String, args: List<String>, options: KNodeSpawnOptions): KNodeSpawnSyncResult =
            fail("spawnSync")

        override fun execSync(command: String, options: KNodeExecOptions): KNodeBuffer =
            fail("execSync")

        override fun execFileSync(file: String, args: List<String>, options: KNodeExecOptions): KNodeBuffer =
            fail("execFileSync")

        override fun fork(modulePath: String, args: List<String>, options: KNodeSpawnOptions): KNodeChildProcess =
            fail("fork")
    }

    val cluster: KNodeClusterModule = object : KNodeClusterModule {
        private fun fail(op: String): Nothing = throw KNodeUnsupportedCapabilityException(
            "node:cluster.$op() is unavailable in browser sandboxes; use WebWorkerThreadsModule"
        )

        override val isPrimary: Boolean = true
        override val isWorker: Boolean = false
        override val worker: KNodeClusterWorker? = null
        override val workers: Map<Int, KNodeClusterWorker> = emptyMap()
        override val settings: KNodeClusterSettings = KNodeClusterSettings()

        override fun setupPrimary(settings: KNodeClusterSettings) = fail("setupPrimary")
        override fun fork(env: Map<String, String>): KNodeClusterWorker = fail("fork")
        override fun disconnect(callback: (() -> Unit)?) = fail("disconnect")
        override fun onFork(listener: (KNodeClusterWorker) -> Unit): KNodeDisposable = fail("onFork")
        override fun onExit(listener: (KNodeClusterWorker, Int?, String?) -> Unit): KNodeDisposable = fail("onExit")
    }

    val readline: KNodeReadlineModule = object : KNodeReadlineModule {
        private fun fail(op: String): Nothing = throw KNodeUnsupportedCapabilityException(
            "node:readline.$op() requires terminal/line-stream TTY primitives unavailable in browser sandboxes"
        )

        override fun createInterface(options: KNodeReadlineOptions): KNodeReadlineInterface = fail("createInterface")
        override fun clearLine(stream: KNodeWritable, dir: Int): Boolean = fail("clearLine")
        override fun clearScreenDown(stream: KNodeWritable): Boolean = fail("clearScreenDown")
        override fun cursorTo(stream: KNodeWritable, x: Int, y: Int?): Boolean = fail("cursorTo")
        override fun moveCursor(stream: KNodeWritable, dx: Int, dy: Int): Boolean = fail("moveCursor")
    }

    private class WebVmContext(initial: Map<String, Any?>) : KNodeVmContext {
        private val entries = LinkedHashMap<String, Any?>(initial)

        override fun get(key: String): Any? = entries[key]

        override fun set(key: String, value: Any?) {
            entries[key] = value
        }

        override fun snapshot(): Map<String, Any?> = LinkedHashMap(entries)
    }

    private class WebInspectorSession : KNodeInspectorSession {
        private var connected = false
        private var disposed = false
        private val notificationListeners = mutableListOf<(String, String?) -> Unit>()

        override val isDisposed: Boolean
            get() = disposed

        override fun connect() {
            if (disposed) {
                throw KNodeException("Inspector session is already disposed", code = "ERR_INSPECTOR_CLOSED")
            }
            if (connected) {
                throw KNodeException("Inspector session is already connected", code = "ERR_INSPECTOR_ALREADY_CONNECTED")
            }
            connected = true
        }

        override fun disconnect() {
            connected = false
        }

        override fun post(method: String, paramsJson: String?): KNodePromise<String?> {
            if (disposed || !connected) {
                return KNodePromise.reject(
                    KNodeException("Inspector session is not connected", code = "ERR_INSPECTOR_NOT_CONNECTED")
                )
            }
            return KNodePromise.reject(
                KNodeUnsupportedCapabilityException(
                    "node:inspector.Session.post($method) requires Node.js V8 Inspector Protocol unavailable inside browser pages"
                )
            )
        }

        override fun onNotification(listener: (method: String, paramsJson: String?) -> Unit): KNodeDisposable {
            notificationListeners.add(listener)
            return object : KNodeDisposable {
                override var isDisposed: Boolean = false
                override fun dispose() {
                    if (!isDisposed) {
                        isDisposed = true
                        notificationListeners.remove(listener)
                    }
                }
            }
        }

        override fun dispose() {
            if (!disposed) {
                disposed = true
                connected = false
                notificationListeners.clear()
            }
        }
    }

    val vm: KNodeVmModule = object : KNodeVmModule {
        private fun fail(op: String): Nothing = throw KNodeUnsupportedCapabilityException(
            "node:vm.$op() requires V8 isolated contexts unavailable in browser CSP environments"
        )

        override fun createContext(sandbox: Map<String, Any?>): KNodeVmContext = WebVmContext(sandbox)
        override fun isContext(value: Any?): Boolean = value is WebVmContext
        override fun runInNewContext(code: String, sandbox: Map<String, Any?>, options: KNodeVmScriptOptions): Any? =
            fail("runInNewContext")

        override fun runInThisContext(code: String, options: KNodeVmScriptOptions): Any? =
            fail("runInThisContext")

        override fun compileScript(code: String, options: KNodeVmScriptOptions): KNodeVmScript =
            fail("compileScript")
    }

    val v8: KNodeV8Module = object : KNodeV8Module {
        private fun fail(op: String): Nothing = throw KNodeUnsupportedCapabilityException(
            "node:v8.$op() requires V8 engine bindings unavailable in standard browser Web APIs"
        )

        override fun getHeapStatistics(): KNodeV8HeapStatistics = fail("getHeapStatistics")
        override fun getHeapSpaceStatistics(): List<KNodeV8HeapSpaceStatistics> = fail("getHeapSpaceStatistics")
        override fun serialize(value: Any?): KNodeBuffer = fail("serialize")
        override fun deserialize(buffer: KNodeBuffer): Any? = fail("deserialize")
        override fun setFlagsFromString(flags: String) = fail("setFlagsFromString")
        override fun takeCoverage() = fail("takeCoverage")
        override fun stopCoverage() = fail("stopCoverage")
    }

    val inspector: KNodeInspectorModule = object : KNodeInspectorModule {
        private fun fail(op: String): Nothing = throw KNodeUnsupportedCapabilityException(
            "node:inspector.$op() requires Node.js V8 Inspector Protocol unavailable inside browser pages"
        )

        override fun open(port: Int, host: String, wait: Boolean) = fail("open")
        override fun close() = fail("close")
        override fun url(): String? = null
        override fun waitForDebugger() = fail("waitForDebugger")
        override fun createSession(): KNodeInspectorSession = WebInspectorSession()
    }

    val module: KNodeModuleModule = object : KNodeModuleModule {
        override val builtinModules: List<String> =
            (KNodeModuleId.entries.map { it.moduleName } + "stream/web").distinct().sorted()

        override fun isBuiltin(moduleName: String): Boolean =
            KNodeModuleId.fromSpecifier(moduleName) != null

        override fun createRequire(filename: String): (String) -> Any? = { specifier ->
            if (isBuiltin(specifier)) {
                KNode.require(specifier)
            } else {
                throw KNodeUnsupportedCapabilityException(
                    "node:module.createRequire() requires CommonJS filesystem loading unavailable in browser environments ($specifier)"
                )
            }
        }

        override fun registerHooks(hooks: KNodeModuleHooks): KNodeDisposable =
            throw KNodeUnsupportedCapabilityException(
                "node:module.registerHooks() requires Node.js loader hooks unavailable in browser environments"
            )

        override fun syncBuiltinESMExports() =
            throw KNodeUnsupportedCapabilityException(
                "node:module.syncBuiltinESMExports() requires Node.js module loader state unavailable in browser environments"
            )
    }
}
