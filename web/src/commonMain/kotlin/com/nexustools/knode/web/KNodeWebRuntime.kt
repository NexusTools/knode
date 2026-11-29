package com.nexustools.knode.web

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess

/**
 * Bootstrap coordinator installing 1:1 Web API built-in module factories, [WebProcessBackend],
 * and [WebEventLoopHook] for Kotlin/JS and Kotlin/WasmJs browser targets.
 */
object KNodeWebRuntime {
    private val initLock = KNodePlatformLock()
    private var installed: Boolean = false

    val eventLoopHook: WebEventLoopHook by lazy { WebEventLoopHook() }
    val processBackend: WebProcessBackend by lazy { WebProcessBackend() }

    val isInstalled: Boolean
        get() = initLock.withLock { installed }

    fun install(eventLoop: KNodeEventLoop = KNodeEventLoop.default) {
        initLock.withLock {
            KNodeProcess.installBackend(processBackend)
            eventLoop.callbackDispatcher = eventLoopHook.defaultDispatcher
            registerBuiltinFactories()
            installed = true
        }
    }

    fun createEventLoop(): KNodeEventLoop =
        KNodeEventLoop(hook = eventLoopHook)

    private fun registerBuiltinFactories() {
        KNodeModuleRegistry.registerFactory(KNodeModuleId.FS) { WebFsModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.PATH) { WebPathModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.OS) { WebOsModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.STREAM) { WebStreamModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.NET) { WebUnsupportedCapabilityModules.net }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.TLS) { WebUnsupportedCapabilityModules.tls }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.DGRAM) { WebUnsupportedCapabilityModules.dgram }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.DNS) { WebUnsupportedCapabilityModules.dns }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.HTTP) { WebHttpModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.HTTPS) { WebHttpsModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.HTTP2) { WebUnsupportedCapabilityModules.http2 }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.CRYPTO) { WebCryptoModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.ZLIB) { WebZlibModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.URL) { WebUrlModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.QUERYSTRING) { WebQueryStringModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.PUNYCODE) { WebPunycodeModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.UTIL) { WebUtilModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.STRING_DECODER) { WebStringDecoderModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.ASSERT) { WebAssertModule }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.TIMERS) { WebTimersModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.CONSOLE) { WebConsoleModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.TTY) { WebUnsupportedCapabilityModules.tty }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.CHILD_PROCESS) { WebUnsupportedCapabilityModules.childProcess }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.WORKER_THREADS) { WebWorkerThreadsModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.CLUSTER) { WebUnsupportedCapabilityModules.cluster }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.READLINE) { WebUnsupportedCapabilityModules.readline }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.PERF_HOOKS) { WebPerfHooksModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.ASYNC_HOOKS) { WebAsyncHooksModule }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.DIAGNOSTICS_CHANNEL) { WebDiagnosticsChannelModule }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.VM) { WebUnsupportedCapabilityModules.vm }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.V8) { WebUnsupportedCapabilityModules.v8 }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.INSPECTOR) { WebUnsupportedCapabilityModules.inspector }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.MODULE) { WebUnsupportedCapabilityModules.module }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.FETCH) { WebFetchModule() }
        KNodeModuleRegistry.registerFactory(KNodeModuleId.WEBSTREAMS) { WebWebStreamsModule() }
    }
}
