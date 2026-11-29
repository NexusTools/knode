package com.nexustools.knode.desktop.macos

import com.nexustools.knode.apple.AppleDynamicLibraryLoader
import com.nexustools.knode.apple.AppleEventLoopHook
import com.nexustools.knode.apple.AppleProcessBackend
import com.nexustools.knode.apple.AppleRuntime
import com.nexustools.knode.loop.KNodeEventLoop

/**
 * macOS desktop runtime coordinator delegating directly to `:apple` ([AppleRuntime],
 * [AppleDynamicLibraryLoader], [AppleProcessBackend], [AppleEventLoopHook]).
 */
object MacosDesktopRuntime {
    val dynamicLibraryLoader: AppleDynamicLibraryLoader
        get() = AppleDynamicLibraryLoader

    val eventLoopHook: AppleEventLoopHook
        get() = AppleRuntime.eventLoopHook

    val processBackend: AppleProcessBackend
        get() = AppleRuntime.processBackend

    val isInstalled: Boolean
        get() = AppleRuntime.isInstalled

    fun install(
        eventLoop: KNodeEventLoop = KNodeEventLoop.default,
        lazyDynamicLoading: Boolean = false
    ) {
        AppleRuntime.install(eventLoop = eventLoop, lazyDynamicLoading = lazyDynamicLoading)
    }

    fun createEventLoop(): KNodeEventLoop = AppleRuntime.createEventLoop()
}
