package com.nexustools.knode.ipc

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise

/**
 * Platform dispatcher bridging blocking desktop IPC operations onto worker threads / IO pools
 * while executing non-blocking event-loop work cleanly on JS/Wasm.
 */
internal expect object IpcAsyncExecutor {
    fun <T> submitPromise(
        eventLoop: KNodeEventLoop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default,
        task: () -> T
    ): KNodePromise<T>

    suspend fun <T> runOffload(block: () -> T): T
}
