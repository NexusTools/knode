package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException

internal actual object WorkerThreadRuntime {
    private var jsWorkerContext: WorkerContextState? = null

    actual fun currentContext(): WorkerContextState? = jsWorkerContext

    actual fun setCurrentContext(context: WorkerContextState?) {
        jsWorkerContext = context
    }

    actual fun startWorkerThread(name: String, block: () -> Unit): WorkerThreadHandle {
        throw KNodeUnsupportedCapabilityException(
            capability = "worker_threads.Worker",
            message = "Synchronous JS/Wasm worker threads are unsupported; use a registered JS/Node worker runtime"
        )
    }
}
