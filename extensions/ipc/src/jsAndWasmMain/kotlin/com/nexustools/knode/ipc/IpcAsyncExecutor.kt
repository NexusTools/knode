package com.nexustools.knode.ipc

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise

internal actual object IpcAsyncExecutor {
    actual fun <T> submitPromise(
        eventLoop: KNodeEventLoop,
        task: () -> T
    ): KNodePromise<T> = KNodePromise.resolve(Unit, eventLoop).then { task() }

    actual suspend fun <T> runOffload(block: () -> T): T = block()
}
