package com.nexustools.knode.modules.workerthreads

internal actual object WorkerThreadRuntime {
    private var jsWorkerContext: WorkerContextState? = null

    actual fun currentContext(): WorkerContextState? = jsWorkerContext

    actual fun setCurrentContext(context: WorkerContextState?) {
        jsWorkerContext = context
    }

    actual fun startWorkerThread(name: String, block: () -> Unit): WorkerThreadHandle {
        block()
        return object : WorkerThreadHandle {
            override fun close() {}
        }
    }
}
