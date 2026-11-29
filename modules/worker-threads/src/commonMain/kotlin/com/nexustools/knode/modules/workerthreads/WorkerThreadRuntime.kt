package com.nexustools.knode.modules.workerthreads

internal interface WorkerThreadHandle {
    fun close()
}

internal expect object WorkerThreadRuntime {
    fun currentContext(): WorkerContextState?
    fun setCurrentContext(context: WorkerContextState?)
    fun startWorkerThread(name: String, block: () -> Unit): WorkerThreadHandle
}
