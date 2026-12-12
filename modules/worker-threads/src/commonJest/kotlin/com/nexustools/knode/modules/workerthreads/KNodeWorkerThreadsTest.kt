package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.KNode
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeWorkerOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeWorkerThreads")
val knodeWorkerThreadsSuite = jestSuite("KNodeWorkerThreads") {
    afterEach {
        KNodeWorkerThreads.unregisterWorkerEntry("echo-worker")
        KNodeModuleRegistry.clear()
    }

    describe("KNodeWorkerThreads") {
        it("messageChannelAndWorkerThreadExecuteConcurrently") {
            KNodeModuleRegistry.registerProvider(KNodeWorkerThreadsModuleProvider)
            expect(KNode.workerThreads).toBe(KNodeWorkerThreads)
            expect(KNode.isModuleLoaded(KNodeModuleId.WORKER_THREADS)).toBe(true)

            if (!KNodeWorkerThreads.isNativeBackend()) {
                return@it
            }

            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            try {
                val channel = KNodeWorkerThreads.createMessageChannel()
                val received = mutableListOf<Any?>()
                loop.withCurrent {
                    channel.port2.onMessage { msg ->
                        received.add(msg)
                        if (received.size >= 2) {
                            channel.port1.close()
                            channel.port2.close()
                        }
                    }
                    channel.port1.postMessage("hello")
                    channel.port1.postMessage(42)
                }
                loop.run()
                expect(received).toEqual(listOf<Any?>("hello", 42))

                expect(KNodeWorkerThreads.isMainThread).toBe(true)
                expect(KNodeWorkerThreads.threadId).toBe(0)

                KNodeWorkerThreads.registerWorkerEntry("echo-worker") { data, port ->
                    expect(KNodeWorkerThreads.isMainThread).toBe(false)
                    expect(KNodeWorkerThreads.threadId > 0).toBe(true)
                    expect(KNodeWorkerThreads.parentPort).toBe(port)
                    port.onMessage { incoming ->
                        port.postMessage("worker:${data}:$incoming")
                        port.close()
                    }
                    0
                }

                val workerLoop = KNodeEventLoop()
                val prevWorkerLoop = KNodeEventLoop.setCurrent(workerLoop)
                val workerMessages = mutableListOf<Any?>()
                var exitedCode = -1
                try {
                    workerLoop.withCurrent {
                        val worker = KNodeWorkerThreads.createWorker("echo-worker", KNodeWorkerOptions(workerData = "init"))
                        expect(worker.threadId > 0).toBe(true)
                        worker.onMessage { msg -> workerMessages.add(msg) }
                        worker.onExit { code -> exitedCode = code }
                        worker.postMessage("ping")
                    }
                    workerLoop.run()
                } finally {
                    KNodeEventLoop.setCurrent(prevWorkerLoop)
                }
                expect(workerMessages).toEqual(listOf<Any?>("worker:init:ping"))
                expect(exitedCode).toBe(0)
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
        }
    }
}
