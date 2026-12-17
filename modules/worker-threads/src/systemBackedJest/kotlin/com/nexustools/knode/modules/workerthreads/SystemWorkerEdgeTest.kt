package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeWorkerOptions

@JestSuite("SystemWorkerEdge")
val systemWorkerEdgeSuite = jestSuite("SystemWorkerEdge") {
    describe("Worker thread error, missing entrypoint, ref/unref, and termination edge cases") {
        it("reports missing worker entrypoint and handles throwing entrypoints cleanly") {
            val loop = KNodeEventLoop()
            val entryMissing = "edge-missing-worker"
            val entryThrows = "edge-throwing-worker"
            val entryActive = "edge-active-worker"

            KNodeWorkerThreads.registerWorkerEntry(entryThrows) { _, _ ->
                throw IllegalStateException("worker-entrypoint-boom")
            }
            KNodeWorkerThreads.registerWorkerEntry(entryActive) { _, port ->
                // Keep worker loop alive until parent terminates it
                port.onMessage { }
                port.postMessage("ready")
                0
            }

            try {
                loop.withCurrent {
                    val missingWorker = Worker(101, entryMissing, KNodeWorkerOptions(name = "missing-w"))
                    expect(missingWorker.stdin).toBeNull()
                    var missingErr: Throwable? = null
                    var missingExit = -1
                    var onlineSeen = 0
                    missingWorker.onOnline { onlineSeen++ }
                    missingWorker.onError { missingErr = it }
                    missingWorker.onExit { missingExit = it }
                    missingWorker.unref()
                    missingWorker.ref()
                    missingWorker.start()
                    loop.run()
                    expect(onlineSeen).toBe(1)
                    expect(missingErr).toBeNotNull()
                    expect(missingExit).toBe(1)
                    // Calling terminate() after worker already exited resolves with cached exitCode
                    var termCode = -1
                    missingWorker.terminate().then { termCode = it }
                    loop.run()
                    expect(termCode).toBe(1)
                    missingWorker.dispose()
                    missingWorker.dispose()
                    expect(missingWorker.isDisposed).toBe(true)

                    val throwingWorker = Worker(102, entryThrows, KNodeWorkerOptions(workerData = "x"))
                    var throwErr: Throwable? = null
                    var throwExit = -1
                    throwingWorker.onError { throwErr = it }
                    throwingWorker.onExit { throwExit = it }
                    throwingWorker.start()
                    loop.run()
                    expect(throwErr?.message).toBe("worker-entrypoint-boom")
                    expect(throwExit).toBe(1)
                    throwingWorker.dispose()

                    // Active worker terminated while running its event loop
                    val activeWorker = Worker(103, entryActive, KNodeWorkerOptions(name = "active-w"))
                    var activeExit = -1
                    var terminatedCode = -1
                    activeWorker.onMessage { msg ->
                        if (msg == "ready") {
                            activeWorker.terminate().then { terminatedCode = it }
                        }
                    }
                    activeWorker.onExit { activeExit = it }
                    activeWorker.start()
                    loop.run()
                    expect(activeExit).toBe(1)
                    expect(terminatedCode).toBe(1)
                    activeWorker.dispose()
                }
            } finally {
                KNodeWorkerThreads.unregisterWorkerEntry(entryThrows)
                KNodeWorkerThreads.unregisterWorkerEntry(entryActive)
            }
        }
    }
}
