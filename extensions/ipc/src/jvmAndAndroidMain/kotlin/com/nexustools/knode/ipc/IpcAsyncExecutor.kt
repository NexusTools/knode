package com.nexustools.knode.ipc

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.system.io.KNodeIoDispatcher

internal actual object IpcAsyncExecutor {
    actual fun <T> submitPromise(
        eventLoop: KNodeEventLoop,
        task: () -> T
    ): KNodePromise<T> = KNodeIoDispatcher.shared.submit(eventLoop, task)

    actual suspend fun <T> runOffload(block: () -> T): T =
        KNodeIoDispatcher.shared.run(block)
}
