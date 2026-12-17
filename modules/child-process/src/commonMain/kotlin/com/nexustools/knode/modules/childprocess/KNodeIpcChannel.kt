package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.io.KNodeDisposable

/**
 * Bidirectional JSON IPC channel attached to a forked child or cluster worker process.
 */
interface KNodeIpcChannel : KNodeDisposable {
    val connected: Boolean
    fun send(message: Any?): Boolean
    fun disconnect()
    fun onMessage(listener: (Any?) -> Unit): KNodeDisposable
    fun onDisconnect(listener: () -> Unit): KNodeDisposable
    fun onError(listener: (Throwable) -> Unit): KNodeDisposable
}
