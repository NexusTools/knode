package com.nexustools.knode.nodejs

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

/**
 * Bootstrapper registering lazy 1:1 Node.js built-in module factories into [KNodeModuleRegistry]
 * and installing [NodeJsProcessBackend] and [NodeJsEventLoopHook].
 * Never invokes `requireBuiltin` during [install].
 */
object KNodeNodeJsRuntime {
    private var installed: Boolean = false
    private var cachedEventLoopHook: NodeJsEventLoopHook? = null
    private var cachedProcessBackend: NodeJsProcessBackend? = null

    val eventLoopHook: NodeJsEventLoopHook
        get() = cachedEventLoopHook ?: NodeJsEventLoopHook().also { cachedEventLoopHook = it }

    val processBackend: NodeJsProcessBackend
        get() = cachedProcessBackend ?: NodeJsProcessBackend().also { cachedProcessBackend = it }

    val isInstalled: Boolean
        get() = installed

    fun install() {
        install(KNodeEventLoop.default)
    }

    fun install(eventLoop: KNodeEventLoop) {
        KNodeModuleRegistry.registerFactory(KNodeModuleId.FS) { NodeJsFsModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.PATH) { NodeJsPathModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.OS) { NodeJsOsModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.STREAM) { NodeJsStreamModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.NET) { NodeJsNetModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.TLS) { NodeJsTlsModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.DGRAM) { NodeJsDgramModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.DNS) { NodeJsDnsModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.HTTP) { NodeJsHttpModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.HTTPS) { NodeJsHttpsModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.HTTP2) { NodeJsHttp2Module() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.CRYPTO) { NodeJsCryptoModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.ZLIB) { NodeJsZlibModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.URL) { NodeJsUrlModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.QUERYSTRING) { NodeJsQueryStringModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.PUNYCODE) { NodeJsPunycodeModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.UTIL) { NodeJsUtilModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.STRING_DECODER) { NodeJsStringDecoderModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.ASSERT) { NodeJsAssertModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.TIMERS) { NodeJsTimersModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.CONSOLE) { NodeJsConsoleModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.TTY) { NodeJsTtyModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.CHILD_PROCESS) { NodeJsChildProcessModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.WORKER_THREADS) { NodeJsWorkerThreadsModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.CLUSTER) { NodeJsClusterModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.READLINE) { NodeJsReadlineModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.PERF_HOOKS) { NodeJsPerfHooksModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.ASYNC_HOOKS) { NodeJsAsyncHooksModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.DIAGNOSTICS_CHANNEL) { NodeJsDiagnosticsChannelModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.VM) { NodeJsVmModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.V8) { NodeJsV8Module() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.INSPECTOR) { NodeJsInspectorModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.MODULE) { NodeJsModuleLoaderModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.FETCH) { NodeJsFetchModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.WEBSTREAMS) { NodeJsWebStreamsModule() }

        KNodeProcess.installBackend(processBackend)
        eventLoop.callbackDispatcher = eventLoopHook.defaultDispatcher
        installed = true
    }

    fun createEventLoop(): KNodeEventLoop = KNodeEventLoop(hook = eventLoopHook)
}
