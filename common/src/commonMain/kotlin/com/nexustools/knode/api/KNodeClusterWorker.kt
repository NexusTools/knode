package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable

/**
 * Worker process descriptor managed by [KNodeClusterModule].
 */
interface KNodeClusterWorker : KNodeDisposable {
    val id: Int
    val process: KNodeChildProcess
    val exitedAfterDisconnect: Boolean

    fun send(message: Any?): Boolean
    fun kill(signal: String = "SIGTERM")
    fun disconnect()
    fun isConnected(): Boolean
    fun isDead(): Boolean

    fun onMessage(listener: (Any?) -> Unit): KNodeDisposable
    fun onExit(listener: (code: Int?, signal: String?) -> Unit): KNodeDisposable
    fun onDisconnect(listener: () -> Unit): KNodeDisposable
    fun onError(listener: (Throwable) -> Unit): KNodeDisposable
}
