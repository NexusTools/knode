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
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeLazyModuleSlot
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * Primary consumer entry point providing lazy per-module slots and `require`/`getBuiltinModule`
 * lookup across all 35 built-in `knode` modules.
 */
object KNode {
    private inline fun <reified T : KNodeBuiltinModule> lazySlot(id: KNodeModuleId): KNodeLazyModuleSlot<T> =
        KNodeLazyModuleSlot(id) {
            val loaded = KNodeModuleRegistry.getOrLoad(id)
            loaded as? T
                ?: throw KNodeException(
                    message = "Registered provider for '${id.specifier}' does not implement expected contract",
                    code = "ERR_INVALID_MODULE_CONTRACT"
                )
        }

    val fsSlot: KNodeLazyModuleSlot<KNodeFsModule> = lazySlot(KNodeModuleId.FS)
    val pathSlot: KNodeLazyModuleSlot<KNodePathModule> = lazySlot(KNodeModuleId.PATH)
    val osSlot: KNodeLazyModuleSlot<KNodeOsModule> = lazySlot(KNodeModuleId.OS)
    val streamSlot: KNodeLazyModuleSlot<KNodeStreamModule> = lazySlot(KNodeModuleId.STREAM)
    val netSlot: KNodeLazyModuleSlot<KNodeNetModule> = lazySlot(KNodeModuleId.NET)
    val tlsSlot: KNodeLazyModuleSlot<KNodeTlsModule> = lazySlot(KNodeModuleId.TLS)
    val dgramSlot: KNodeLazyModuleSlot<KNodeDgramModule> = lazySlot(KNodeModuleId.DGRAM)
    val dnsSlot: KNodeLazyModuleSlot<KNodeDnsModule> = lazySlot(KNodeModuleId.DNS)
    val httpSlot: KNodeLazyModuleSlot<KNodeHttpModule> = lazySlot(KNodeModuleId.HTTP)
    val httpsSlot: KNodeLazyModuleSlot<KNodeHttpsModule> = lazySlot(KNodeModuleId.HTTPS)
    val http2Slot: KNodeLazyModuleSlot<KNodeHttp2Module> = lazySlot(KNodeModuleId.HTTP2)
    val cryptoSlot: KNodeLazyModuleSlot<KNodeCryptoModule> = lazySlot(KNodeModuleId.CRYPTO)
    val zlibSlot: KNodeLazyModuleSlot<KNodeZlibModule> = lazySlot(KNodeModuleId.ZLIB)
    val urlSlot: KNodeLazyModuleSlot<KNodeUrlModule> = lazySlot(KNodeModuleId.URL)
    val querystringSlot: KNodeLazyModuleSlot<KNodeQuerystringModule> = lazySlot(KNodeModuleId.QUERYSTRING)
    val punycodeSlot: KNodeLazyModuleSlot<KNodePunycodeModule> = lazySlot(KNodeModuleId.PUNYCODE)
    val utilSlot: KNodeLazyModuleSlot<KNodeUtilModule> = lazySlot(KNodeModuleId.UTIL)
    val stringDecoderSlot: KNodeLazyModuleSlot<KNodeStringDecoderModule> = lazySlot(KNodeModuleId.STRING_DECODER)
    val assertSlot: KNodeLazyModuleSlot<KNodeAssertModule> = lazySlot(KNodeModuleId.ASSERT)
    val timersSlot: KNodeLazyModuleSlot<KNodeTimersModule> = lazySlot(KNodeModuleId.TIMERS)
    val consoleSlot: KNodeLazyModuleSlot<KNodeConsoleModule> = lazySlot(KNodeModuleId.CONSOLE)
    val ttySlot: KNodeLazyModuleSlot<KNodeTtyModule> = lazySlot(KNodeModuleId.TTY)
    val childProcessSlot: KNodeLazyModuleSlot<KNodeChildProcessModule> = lazySlot(KNodeModuleId.CHILD_PROCESS)
    val workerThreadsSlot: KNodeLazyModuleSlot<KNodeWorkerThreadsModule> = lazySlot(KNodeModuleId.WORKER_THREADS)
    val clusterSlot: KNodeLazyModuleSlot<KNodeClusterModule> = lazySlot(KNodeModuleId.CLUSTER)
    val readlineSlot: KNodeLazyModuleSlot<KNodeReadlineModule> = lazySlot(KNodeModuleId.READLINE)
    val perfHooksSlot: KNodeLazyModuleSlot<KNodePerfHooksModule> = lazySlot(KNodeModuleId.PERF_HOOKS)
    val asyncHooksSlot: KNodeLazyModuleSlot<KNodeAsyncHooksModule> = lazySlot(KNodeModuleId.ASYNC_HOOKS)
    val diagnosticsChannelSlot: KNodeLazyModuleSlot<KNodeDiagnosticsChannelModule> = lazySlot(KNodeModuleId.DIAGNOSTICS_CHANNEL)
    val vmSlot: KNodeLazyModuleSlot<KNodeVmModule> = lazySlot(KNodeModuleId.VM)
    val v8Slot: KNodeLazyModuleSlot<KNodeV8Module> = lazySlot(KNodeModuleId.V8)
    val inspectorSlot: KNodeLazyModuleSlot<KNodeInspectorModule> = lazySlot(KNodeModuleId.INSPECTOR)
    val moduleSlot: KNodeLazyModuleSlot<KNodeModuleModule> = lazySlot(KNodeModuleId.MODULE)
    val fetchSlot: KNodeLazyModuleSlot<KNodeFetchModule> = lazySlot(KNodeModuleId.FETCH)
    val webstreamsSlot: KNodeLazyModuleSlot<KNodeWebstreamsModule> = lazySlot(KNodeModuleId.WEBSTREAMS)

    private val allSlots: Map<KNodeModuleId, KNodeLazyModuleSlot<out KNodeBuiltinModule>> = mapOf(
        KNodeModuleId.FS to fsSlot,
        KNodeModuleId.PATH to pathSlot,
        KNodeModuleId.OS to osSlot,
        KNodeModuleId.STREAM to streamSlot,
        KNodeModuleId.NET to netSlot,
        KNodeModuleId.TLS to tlsSlot,
        KNodeModuleId.DGRAM to dgramSlot,
        KNodeModuleId.DNS to dnsSlot,
        KNodeModuleId.HTTP to httpSlot,
        KNodeModuleId.HTTPS to httpsSlot,
        KNodeModuleId.HTTP2 to http2Slot,
        KNodeModuleId.CRYPTO to cryptoSlot,
        KNodeModuleId.ZLIB to zlibSlot,
        KNodeModuleId.URL to urlSlot,
        KNodeModuleId.QUERYSTRING to querystringSlot,
        KNodeModuleId.PUNYCODE to punycodeSlot,
        KNodeModuleId.UTIL to utilSlot,
        KNodeModuleId.STRING_DECODER to stringDecoderSlot,
        KNodeModuleId.ASSERT to assertSlot,
        KNodeModuleId.TIMERS to timersSlot,
        KNodeModuleId.CONSOLE to consoleSlot,
        KNodeModuleId.TTY to ttySlot,
        KNodeModuleId.CHILD_PROCESS to childProcessSlot,
        KNodeModuleId.WORKER_THREADS to workerThreadsSlot,
        KNodeModuleId.CLUSTER to clusterSlot,
        KNodeModuleId.READLINE to readlineSlot,
        KNodeModuleId.PERF_HOOKS to perfHooksSlot,
        KNodeModuleId.ASYNC_HOOKS to asyncHooksSlot,
        KNodeModuleId.DIAGNOSTICS_CHANNEL to diagnosticsChannelSlot,
        KNodeModuleId.VM to vmSlot,
        KNodeModuleId.V8 to v8Slot,
        KNodeModuleId.INSPECTOR to inspectorSlot,
        KNodeModuleId.MODULE to moduleSlot,
        KNodeModuleId.FETCH to fetchSlot,
        KNodeModuleId.WEBSTREAMS to webstreamsSlot
    )

    val fs: KNodeFsModule get() = fsSlot.get()
    val path: KNodePathModule get() = pathSlot.get()
    val os: KNodeOsModule get() = osSlot.get()
    val stream: KNodeStreamModule get() = streamSlot.get()
    val net: KNodeNetModule get() = netSlot.get()
    val tls: KNodeTlsModule get() = tlsSlot.get()
    val dgram: KNodeDgramModule get() = dgramSlot.get()
    val dns: KNodeDnsModule get() = dnsSlot.get()
    val http: KNodeHttpModule get() = httpSlot.get()
    val https: KNodeHttpsModule get() = httpsSlot.get()
    val http2: KNodeHttp2Module get() = http2Slot.get()
    val crypto: KNodeCryptoModule get() = cryptoSlot.get()
    val zlib: KNodeZlibModule get() = zlibSlot.get()
    val url: KNodeUrlModule get() = urlSlot.get()
    val querystring: KNodeQuerystringModule get() = querystringSlot.get()
    val punycode: KNodePunycodeModule get() = punycodeSlot.get()
    val util: KNodeUtilModule get() = utilSlot.get()
    val stringDecoder: KNodeStringDecoderModule get() = stringDecoderSlot.get()
    val assert: KNodeAssertModule get() = assertSlot.get()
    val timers: KNodeTimersModule get() = timersSlot.get()
    val console: KNodeConsoleModule get() = consoleSlot.get()
    val tty: KNodeTtyModule get() = ttySlot.get()
    val childProcess: KNodeChildProcessModule get() = childProcessSlot.get()
    val workerThreads: KNodeWorkerThreadsModule get() = workerThreadsSlot.get()
    val cluster: KNodeClusterModule get() = clusterSlot.get()
    val readline: KNodeReadlineModule get() = readlineSlot.get()
    val perfHooks: KNodePerfHooksModule get() = perfHooksSlot.get()
    val asyncHooks: KNodeAsyncHooksModule get() = asyncHooksSlot.get()
    val diagnosticsChannel: KNodeDiagnosticsChannelModule get() = diagnosticsChannelSlot.get()
    val vm: KNodeVmModule get() = vmSlot.get()
    val v8: KNodeV8Module get() = v8Slot.get()
    val inspector: KNodeInspectorModule get() = inspectorSlot.get()
    val module: KNodeModuleModule get() = moduleSlot.get()
    val fetch: KNodeFetchModule get() = fetchSlot.get()
    val webstreams: KNodeWebstreamsModule get() = webstreamsSlot.get()

    fun slot(id: KNodeModuleId): KNodeLazyModuleSlot<out KNodeBuiltinModule> =
        allSlots[id] ?: throw KNodeException("No slot registered for module ${id.specifier}")

    fun require(specifier: String): KNodeBuiltinModule {
        val id = KNodeModuleId.fromSpecifier(specifier)
            ?: throw KNodeException(
                message = "Cannot find built-in module '$specifier'",
                code = "ERR_UNKNOWN_BUILTIN_MODULE"
            )
        return slot(id).get()
    }

    fun getBuiltinModule(specifier: String): KNodeBuiltinModule? {
        val id = KNodeModuleId.fromSpecifier(specifier) ?: return null
        val existingSlot = allSlots[id] ?: return null
        if (existingSlot.isLoaded) return existingSlot.get()
        if (!KNodeModuleRegistry.isRegistered(id) && !KNodeModuleRegistry.lazyDynamicLoadingEnabled) {
            return null
        }
        return if (KNodeModuleRegistry.getOrNull(id) != null) existingSlot.get() else null
    }

    fun isModuleLoaded(id: KNodeModuleId): Boolean = KNodeModuleRegistry.isLoaded(id)

    internal fun resetSlot(id: KNodeModuleId) {
        allSlots[id]?.reset()
    }

    internal fun resetSlots() {
        for (slot in allSlots.values) {
            slot.reset()
        }
    }
}
