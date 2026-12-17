package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.api.KNodeMessagePort
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeWorkerOptions

@JestSuite("WorkerThreadsExtended")
val workerThreadsExtendedSuite = jestSuite("WorkerThreadsExtended") {
    val registeredEntries = mutableListOf<String>()

    fun registerTempEntry(name: String, fn: (Any?, KNodeMessagePort) -> Int) {
        registeredEntries.add(name)
        KNodeWorkerThreads.registerWorkerEntry(name, fn)
    }

    afterEach {
        for (name in registeredEntries) {
            KNodeWorkerThreads.unregisterWorkerEntry(name)
        }
        registeredEntries.clear()
    }

    describe("WorkerThreadsExtended") {
        it("messageChannelQueuesBeforeStartSupportsRefUnrefAndClosesCleanly") {
            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            try {
                val channel = MessageChannel(loop)
                val p1 = channel.port1 as MessagePort
                val p2 = channel.port2 as MessagePort

                // Messages posted before p2.start() are buffered and drained upon onMessage()/start()
                p1.postMessage("queued-1")
                p1.postMessage("queued-2")

                val received = mutableListOf<Any?>()
                var p1Closed = false
                var p2Closed = false
                p1.onClose { p1Closed = true }
                p2.onClose { p2Closed = true }

                loop.withCurrent {
                    p2.unref().ref()
                    p2.onMessage { msg ->
                        received.add(msg)
                        if (received.size == 2) {
                            p1.close()
                            p2.close()
                            p2.close() // double close idempotent
                        }
                    }
                }
                loop.run()

                expect(received).toEqual(listOf<Any?>("queued-1", "queued-2"))
                expect(p1Closed).toBe(true)
                expect(p2Closed).toBe(true)
                expect(channel.isDisposed).toBe(true)
                // Post after close is ignored cleanly
                p1.postMessage("ignored")
                channel.dispose()
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
        }

        it("workerHandlesErrorsTerminationOnlineEventAndEntryRegistry") {
            if (!KNodeWorkerThreads.isNativeBackend()) {
                return@it
            }
            expect(KNodeWorkerThreads.parentPort).toBeNull()
            expect(KNodeWorkerThreads.workerData).toBeNull()
            expect(KNodeWorkerThreads.isMainThread).toBe(true)

            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            try {
                // 1. Missing worker entrypoint emits error & exits with code 1
                var missingErr: Throwable? = null
                var missingExit = -1
                loop.withCurrent {
                    val missingWorker = KNodeWorkerThreads.createWorker("unregistered-entry-xyz")
                    expect(missingWorker.stdin).toBeNull()
                    missingWorker.onError { missingErr = it }
                    missingWorker.onExit { missingExit = it }
                }
                loop.run()
                expect((missingErr as? KNodeException)?.code).toBe("ERR_MODULE_NOT_FOUND")
                expect(missingExit).toBe(1)

                // 2. Throwing worker entrypoint emits error & exits with code 1
                registerTempEntry("throwing-worker") { _, _ ->
                    throw IllegalStateException("worker boom")
                }
                var thrownErr: Throwable? = null
                var thrownExit = -1
                loop.withCurrent {
                    val w = KNodeWorkerThreads.createWorker("throwing-worker")
                    w.onError { thrownErr = it }
                    w.onExit { thrownExit = it }
                }
                loop.run()
                expect(thrownErr?.message).toBe("worker boom")
                expect(thrownExit).toBe(1)

                // 3. Long-lived worker terminated via worker.terminate()
                registerTempEntry("interval-worker") { data, port ->
                    val currentLoop = KNodeEventLoop.current()
                    currentLoop.setInterval(20L) {
                        port.postMessage("tick:$data")
                    }
                    0
                }
                var onlineFired = false
                var termExitCode = -1
                var resolvedTermCode = -1
                var secondTermCode = -1
                val ticks = mutableListOf<Any?>()
                var workerRef: Worker? = null
                loop.withCurrent {
                    val worker = KNodeWorkerThreads.createWorker(
                        "interval-worker",
                        KNodeWorkerOptions(workerData = "hb", name = "custom-hb")
                    ) as Worker
                    workerRef = worker
                    worker.unref().ref()
                    worker.onOnline { onlineFired = true }
                    worker.onMessage { msg ->
                        ticks.add(msg)
                        if (ticks.size == 1) {
                            worker.terminate().then { resolvedTermCode = it }
                        }
                    }
                    worker.onExit { code -> termExitCode = code }
                }
                loop.run()
                expect(onlineFired).toBe(true)
                expect(ticks.isNotEmpty()).toBe(true)
                expect(termExitCode).toBe(1)
                expect(resolvedTermCode).toBe(1)
                expect(workerRef!!.isDisposed).toBe(true)

                // Calling terminate() after worker already exited resolves immediately with exitCode
                loop.withCurrent {
                    workerRef!!.terminate().then { secondTermCode = it }
                }
                loop.run()
                expect(secondTermCode).toBe(1)
                // 4. Worker stdout and stderr capture streams written from worker context
                registerTempEntry("stdio-worker") { _, port ->
                    KNodeWorkerThreads.workerStdout?.write("out-line\n")
                    KNodeWorkerThreads.workerStderr?.write("err-line\n")
                    port.close()
                    0
                }
                var capturedOut = ""
                var capturedErr = ""
                var stdioExit = -1
                loop.withCurrent {
                    val w = KNodeWorkerThreads.createWorker("stdio-worker")
                    w.stdout.onData { buf -> capturedOut += buf.toString() }
                    w.stderr.onData { buf -> capturedErr += buf.toString() }
                    w.onExit { stdioExit = it }
                }
                loop.run()
                expect(stdioExit).toBe(0)
                expect(capturedOut).toBe("out-line\n")
                expect(capturedErr).toBe("err-line\n")

                expect(WorkerEntryRegistry.find("interval-worker")).toBeNotNull()
                WorkerEntryRegistry.unregister("interval-worker")
                expect(WorkerEntryRegistry.find("interval-worker")).toBeNull()
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
        }
    }
}
