package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable

/**
 * Named diagnostic publish/subscribe channel created by `diagnostics_channel.channel`.
 */
interface KNodeDiagnosticsChannel {
    val name: String
    val hasSubscribers: Boolean

    fun publish(message: Any?)
    fun subscribe(onMessage: (message: Any?, name: String) -> Unit): KNodeDisposable
}
