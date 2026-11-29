package com.nexustools.knode.apple

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess

/**
 * Shared Apple runtime bootstrap coordinator registering [AppleDynamicLibraryLoader],
 * [AppleProcessBackend], and [AppleEventLoopHook].
 */
object AppleRuntime {
    private val lock = KNodePlatformLock()
    private var installedFlag: Boolean = false

    val eventLoopHook: AppleEventLoopHook by lazy { AppleEventLoopHook() }
    val processBackend: AppleProcessBackend by lazy { AppleProcessBackend(eventLoopHook) }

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
