package com.nexustools.knode.jvm

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess

/**
 * Bootstrap coordinator registering headless [KNodeJvmProcessBackend] and [KNodeJvmEventLoopHook]
 * into [KNodeProcess] and [KNodeEventLoop].
 */
object KNodeJvmRuntime {
    private val initLock = KNodePlatformLock()
    private var installed: Boolean = false

    val eventLoopHook: KNodeJvmEventLoopHook by lazy { KNodeJvmEventLoopHook() }
    val processBackend: KNodeJvmProcessBackend by lazy { KNodeJvmProcessBackend() }

    val isInstalled: Boolean
        get() = initLock.withLock { installed }

    fun install(
        eventLoop: KNodeEventLoop = KNodeEventLoop.default,
        lazyDynamicLoading: Boolean = false
    ) {
        initLock.withLock {
            KNodeProcess.installBackend(processBackend)
            eventLoop.callbackDispatcher = eventLoopHook.defaultDispatcher
            if (lazyDynamicLoading) {
                KNodeModuleRegistry.lazyDynamicLoadingEnabled = true
            }
            installed = true
        }
    }

    fun createEventLoop(): KNodeEventLoop =
        KNodeEventLoop(hook = eventLoopHook)
}
