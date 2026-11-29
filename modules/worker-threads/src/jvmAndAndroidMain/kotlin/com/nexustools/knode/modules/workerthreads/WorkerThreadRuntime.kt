package com.nexustools.knode.modules.workerthreads

internal actual object WorkerThreadRuntime {
    private val contextTls = ThreadLocal<WorkerContextState?>()

    actual fun currentContext(): WorkerContextState? = contextTls.get()

    actual fun setCurrentContext(context: WorkerContextState?) {
        if (context == null) {
            contextTls.remove()
        } else {
            contextTls.set(context)
        }
    }

    actual fun startWorkerThread(name: String, block: () -> Unit): WorkerThreadHandle {
        val thread = Thread(block, name)
        thread.isDaemon = true
        thread.start()
        return object : WorkerThreadHandle {
            override fun close() {
                // Worker shuts down via eventLoop stop & port close
            }
        }
    }
}
