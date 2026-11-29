@file:OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.nexustools.knode.modules.workerthreads

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.newSingleThreadContext
import kotlin.native.concurrent.ThreadLocal

@ThreadLocal
private var nativeWorkerContextTls: WorkerContextState? = null

internal actual object WorkerThreadRuntime {
    actual fun currentContext(): WorkerContextState? = nativeWorkerContextTls

    actual fun setCurrentContext(context: WorkerContextState?) {
        nativeWorkerContextTls = context
    }

    actual fun startWorkerThread(name: String, block: () -> Unit): WorkerThreadHandle {
        val dispatcher = newSingleThreadContext(name)
        CoroutineScope(dispatcher).launch {
            try {
                block()
            } finally {
                CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
                    dispatcher.close()
                }
            }
        }
        return object : WorkerThreadHandle {
            override fun close() {
                // Dispatcher cleanup runs off-thread in the worker coroutine's finally block.
            }
        }
    }
}
