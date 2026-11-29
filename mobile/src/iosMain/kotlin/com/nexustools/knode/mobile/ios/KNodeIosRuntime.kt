package com.nexustools.knode.mobile.ios

import com.nexustools.knode.apple.AppleDynamicLibraryLoader
import com.nexustools.knode.apple.AppleEventLoopHook
import com.nexustools.knode.apple.AppleRuntime
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess

/**
 * iOS runtime coordinator bridging `:apple` ([AppleEventLoopHook], [AppleDynamicLibraryLoader])
 * with iOS sandbox paths ([KNodeIosProcessBackend]) and `NWPathMonitor` ([KNodeIosNetworkPathMonitor]).
 */
object KNodeIosRuntime {
    private val lock = KNodePlatformLock()
    private var installedFlag: Boolean = false

    val eventLoopHook: AppleEventLoopHook
        get() = AppleRuntime.eventLoopHook

    val processBackend: KNodeIosProcessBackend by lazy {
        KNodeIosProcessBackend(eventLoopHook = eventLoopHook)
    }

    val networkPathMonitor: KNodeIosNetworkPathMonitor by lazy {
        KNodeIosNetworkPathMonitor()
    }

    val isInstalled: Boolean
        get() = lock.withLock { installedFlag }

    fun install(
        eventLoop: KNodeEventLoop = KNodeEventLoop.default,
        lazyDynamicLoading: Boolean = false
    ) {
        lock.withLock {
            AppleDynamicLibraryLoader.registerHook()
            KNodeProcess.installBackend(processBackend)
            eventLoop.callbackDispatcher = eventLoopHook.defaultDispatcher
            if (lazyDynamicLoading) {
                KNodeModuleRegistry.lazyDynamicLoadingEnabled = true
            }
            installedFlag = true
        }
    }

    fun createEventLoop(): KNodeEventLoop =
        KNodeEventLoop(hook = eventLoopHook)
}
