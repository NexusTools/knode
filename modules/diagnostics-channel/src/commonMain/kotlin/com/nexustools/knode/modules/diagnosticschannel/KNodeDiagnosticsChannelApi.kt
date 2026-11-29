package com.nexustools.knode.modules.diagnosticschannel

import com.nexustools.knode.api.KNodeDiagnosticsChannel
import com.nexustools.knode.api.KNodeDiagnosticsChannelModule
import com.nexustools.knode.api.KNodeTracingChannel
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Built-in `node:diagnostics_channel` module implementation.
 */
object KNodeDiagnosticsChannelApi : KNodeDiagnosticsChannelModule {
    private val lock = KNodePlatformLock()
    private val channels = linkedMapOf<String, Channel>()

    override fun channel(name: String): Channel = lock.withLock {
        channels.getOrPut(name) { Channel(name) }
    }

    override fun hasSubscribers(name: String): Boolean =
        lock.withLock { channels[name] }?.hasSubscribers == true

    override fun subscribe(
        name: String,
        onMessage: (message: Any?, name: String) -> Unit
    ): KNodeDisposable = channel(name).subscribe(onMessage)

    fun unsubscribe(
        name: String,
        onMessage: (message: Any?, name: String) -> Unit
    ): Boolean = lock.withLock { channels[name] }?.unsubscribe(onMessage) == true

    override fun tracingChannel(name: String): KNodeTracingChannel = TracingChannel(name)
}
