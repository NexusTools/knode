package com.nexustools.knode.desktop.windows

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess

/**
 * Windows desktop runtime bootstrapper registering [Win32DynamicLibraryLoader],
 * [Win32ProcessBackend], and [Win32EventLoopHook].
 */
object Win32DesktopRuntime {
    private val lock = KNodePlatformLock()
    private var installedFlag: Boolean = false

    val eventLoopHook: Win32EventLoopHook by lazy { Win32EventLoopHook() }
    val processBackend: Win32ProcessBackend by lazy { Win32ProcessBackend() }

    val isInstalled: Boolean
        get() = lock.withLock { installedFlag }

    fun install(
        eventLoop: KNodeEventLoop = KNodeEventLoop.default,
        lazyDynamicLoading: Boolean = false
    ) {
        lock.withLock {
            Win32DynamicLibraryLoader.registerHook()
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
