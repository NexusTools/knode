package com.nexustools.knode.desktop.linux

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess

/**
 * Linux desktop runtime bootstrapper registering [PosixDynamicLibraryLoader],
 * [PosixProcessBackend], and [LinuxEpollEventLoopHook].
 */
object LinuxDesktopRuntime {
    private val lock = KNodePlatformLock()
    private var installedFlag: Boolean = false

    val eventLoopHook: LinuxEpollEventLoopHook by lazy { LinuxEpollEventLoopHook() }
    val processBackend: PosixProcessBackend by lazy { PosixProcessBackend() }

    val isInstalled: Boolean
        get() = lock.withLock { installedFlag }

    fun install(
        eventLoop: KNodeEventLoop = KNodeEventLoop.default,
        lazyDynamicLoading: Boolean = false
    ) {
        lock.withLock {
            PosixDynamicLibraryLoader.registerHook()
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
