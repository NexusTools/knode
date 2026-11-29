package com.nexustools.knode.ipc

import com.nexustools.knode.codecs.BinaryCodecRegistry
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Capability discovery and codec registration coordinator for `:extensions:ipc`.
 */
@OptIn(ExperimentalAtomicApi::class)
object IpcExtension {
    private val registered = AtomicBoolean(false)

    val isSupported: Boolean
        get() = IpcPlatformExtensionInfo.isSupported

    val backendName: String
        get() = IpcPlatformExtensionInfo.backendName

    val isSharedMemorySupported: Boolean
        get() = IpcSharedMemoryRing.isSupported

    val isRegistered: Boolean
        get() = registered.load()

    fun registerProviders() {
        BinaryCodecRegistry.register(IpcPacket::class, IpcPacket.CODEC)
        registered.store(true)
    }
}
