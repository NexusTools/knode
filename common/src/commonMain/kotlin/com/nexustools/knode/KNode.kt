package com.nexustools.knode

import com.nexustools.knode.api.KNodeAssertModule
import com.nexustools.knode.api.KNodeAsyncHooksModule
import com.nexustools.knode.api.KNodeChildProcessModule
import com.nexustools.knode.api.KNodeClusterModule
import com.nexustools.knode.api.KNodeConsoleModule
import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.api.KNodeDgramModule
import com.nexustools.knode.api.KNodeDiagnosticsChannelModule
import com.nexustools.knode.api.KNodeDnsModule
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodeHttp2Module
import com.nexustools.knode.api.KNodeHttpModule
import com.nexustools.knode.api.KNodeHttpsModule
import com.nexustools.knode.api.KNodeInspectorModule
import com.nexustools.knode.api.KNodeModuleModule
import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeOsModule
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.api.KNodePerfHooksModule
import com.nexustools.knode.api.KNodePunycodeModule
import com.nexustools.knode.api.KNodeQuerystringModule
import com.nexustools.knode.api.KNodeReadlineModule
import com.nexustools.knode.api.KNodeStreamModule
import com.nexustools.knode.api.KNodeStringDecoderModule
import com.nexustools.knode.api.KNodeTimersModule
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.api.KNodeTtyModule
import com.nexustools.knode.api.KNodeUrlModule
import com.nexustools.knode.api.KNodeUtilModule
import com.nexustools.knode.api.KNodeV8Module
import com.nexustools.knode.api.KNodeVmModule
import com.nexustools.knode.api.KNodeWebstreamsModule
import com.nexustools.knode.api.KNodeWorkerThreadsModule
import com.nexustools.knode.api.KNodeZlibModule
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeImmediateHandle
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * Primary consumer entry point providing lock-free fast-path access and `require`/`getBuiltinModule`
 * lookup across all 35 built-in `knode` modules.
 */
object KNode {
    private inline fun <reified T : KNodeBuiltinModule> resolveModule(id: KNodeModuleId): T {
        val loaded = KNodeModuleRegistry.getFastOrLoad(id)
        return loaded as? T
            ?: throw KNodeException(
                message = "Registered provider for '${id.specifier}' does not implement expected contract",
                code = "ERR_INVALID_MODULE_CONTRACT"
            )
    }

    val fs: KNodeFsModule get() = resolveModule(KNodeModuleId.FS)
    val path: KNodePathModule get() = resolveModule(KNodeModuleId.PATH)
    val os: KNodeOsModule get() = resolveModule(KNodeModuleId.OS)
    val stream: KNodeStreamModule get() = resolveModule(KNodeModuleId.STREAM)
    val net: KNodeNetModule get() = resolveModule(KNodeModuleId.NET)
    val tls: KNodeTlsModule get() = resolveModule(KNodeModuleId.TLS)
    val dgram: KNodeDgramModule get() = resolveModule(KNodeModuleId.DGRAM)
    val dns: KNodeDnsModule get() = resolveModule(KNodeModuleId.DNS)
    val http: KNodeHttpModule get() = resolveModule(KNodeModuleId.HTTP)
    val https: KNodeHttpsModule get() = resolveModule(KNodeModuleId.HTTPS)
    val http2: KNodeHttp2Module get() = resolveModule(KNodeModuleId.HTTP2)
    val crypto: KNodeCryptoModule get() = resolveModule(KNodeModuleId.CRYPTO)
    val zlib: KNodeZlibModule get() = resolveModule(KNodeModuleId.ZLIB)
    val url: KNodeUrlModule get() = resolveModule(KNodeModuleId.URL)
    val querystring: KNodeQuerystringModule get() = resolveModule(KNodeModuleId.QUERYSTRING)
    val punycode: KNodePunycodeModule get() = resolveModule(KNodeModuleId.PUNYCODE)
    val util: KNodeUtilModule get() = resolveModule(KNodeModuleId.UTIL)
    val stringDecoder: KNodeStringDecoderModule get() = resolveModule(KNodeModuleId.STRING_DECODER)
    val assert: KNodeAssertModule get() = resolveModule(KNodeModuleId.ASSERT)
    val timers: KNodeTimersModule get() = resolveModule(KNodeModuleId.TIMERS)
    val console: KNodeConsoleModule get() = resolveModule(KNodeModuleId.CONSOLE)
    val tty: KNodeTtyModule get() = resolveModule(KNodeModuleId.TTY)
    val childProcess: KNodeChildProcessModule get() = resolveModule(KNodeModuleId.CHILD_PROCESS)
    val workerThreads: KNodeWorkerThreadsModule get() = resolveModule(KNodeModuleId.WORKER_THREADS)
    val cluster: KNodeClusterModule get() = resolveModule(KNodeModuleId.CLUSTER)
    val readline: KNodeReadlineModule get() = resolveModule(KNodeModuleId.READLINE)
    val perfHooks: KNodePerfHooksModule get() = resolveModule(KNodeModuleId.PERF_HOOKS)
    val asyncHooks: KNodeAsyncHooksModule get() = resolveModule(KNodeModuleId.ASYNC_HOOKS)
    val diagnosticsChannel: KNodeDiagnosticsChannelModule get() = resolveModule(KNodeModuleId.DIAGNOSTICS_CHANNEL)
    val vm: KNodeVmModule get() = resolveModule(KNodeModuleId.VM)
    val v8: KNodeV8Module get() = resolveModule(KNodeModuleId.V8)
    val inspector: KNodeInspectorModule get() = resolveModule(KNodeModuleId.INSPECTOR)
    val module: KNodeModuleModule get() = resolveModule(KNodeModuleId.MODULE)
    val fetch: KNodeFetchModule get() = resolveModule(KNodeModuleId.FETCH)
    val webstreams: KNodeWebstreamsModule get() = resolveModule(KNodeModuleId.WEBSTREAMS)

    fun setTimeout(delayMs: Long, callback: () -> Unit): KNodeTimerHandle =
        com.nexustools.knode.js.setTimeout(delayMs, callback)

    fun setTimeout(callback: () -> Unit, delayMs: Long = 0L): KNodeTimerHandle =
        com.nexustools.knode.js.setTimeout(callback, delayMs)

    fun clearTimeout(handle: KNodeTimerHandle) {
        com.nexustools.knode.js.clearTimeout(handle)
    }

    fun setInterval(intervalMs: Long, callback: () -> Unit): KNodeTimerHandle =
        com.nexustools.knode.js.setInterval(intervalMs, callback)

    fun setInterval(callback: () -> Unit, intervalMs: Long = 0L): KNodeTimerHandle =
        com.nexustools.knode.js.setInterval(callback, intervalMs)

    fun clearInterval(handle: KNodeTimerHandle) {
        com.nexustools.knode.js.clearInterval(handle)
    }

    fun setImmediate(callback: () -> Unit): KNodeImmediateHandle =
        com.nexustools.knode.js.setImmediate(callback)

    fun clearImmediate(handle: KNodeImmediateHandle) {
        com.nexustools.knode.js.clearImmediate(handle)
    }

    fun queueMicrotask(callback: () -> Unit) {
        com.nexustools.knode.js.queueMicrotask(callback)
    }

    fun structuredClone(value: Any?): Any? =
        com.nexustools.knode.js.structuredClone(value)

    fun atob(encoded: String): String =
        com.nexustools.knode.js.atob(encoded)

    fun btoa(data: String): String =
        com.nexustools.knode.js.btoa(data)

    fun encodeURI(uri: String): String =
        com.nexustools.knode.js.encodeURI(uri)

    fun decodeURI(encodedUri: String): String =
        com.nexustools.knode.js.decodeURI(encodedUri)

    fun encodeURIComponent(component: String): String =
        com.nexustools.knode.js.encodeURIComponent(component)

    fun decodeURIComponent(encodedComponent: String): String =
        com.nexustools.knode.js.decodeURIComponent(encodedComponent)

    fun parseInt(text: String, radix: Int = 0): Double =
        com.nexustools.knode.js.parseInt(text, radix)

    fun parseFloat(text: String): Double =
        com.nexustools.knode.js.parseFloat(text)

    fun isNaN(value: Double): Boolean =
        com.nexustools.knode.js.isNaN(value)

    fun isFinite(value: Double): Boolean =
        com.nexustools.knode.js.isFinite(value)

    fun require(specifier: String): KNodeBuiltinModule {
        val id = KNodeModuleId.fromSpecifier(specifier)
            ?: throw KNodeException(
                message = "Cannot find built-in module '$specifier'",
                code = "ERR_UNKNOWN_BUILTIN_MODULE"
            )
        return KNodeModuleRegistry.getFastOrLoad(id)
    }

    fun getBuiltinModule(specifier: String): KNodeBuiltinModule? {
        val id = KNodeModuleId.fromSpecifier(specifier) ?: return null
        return KNodeModuleRegistry.getFastOrNull(id) ?: KNodeModuleRegistry.getOrNull(id)
    }

    fun isModuleLoaded(id: KNodeModuleId): Boolean = KNodeModuleRegistry.isLoaded(id)

    internal fun resetSlot(id: KNodeModuleId) {
    }

    internal fun resetSlots() {
    }
}
