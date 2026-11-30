package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeWorkerOptions
import com.nexustools.knode.modules.workerthreads.KNodeWorkerThreads
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("WorkerThreadsConformance")
val workerThreadsConformanceSpec = jestSuite("WorkerThreadsConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeWorkerThreads.unregisterWorkerEntry("knode-conformance-echo")
        KNodeModuleRegistry.clear()
    }

    describe("node:worker_threads MessageChannel and Worker lifecycle") {
        it("exposes main-thread identity and delivers bidirectional MessageChannel messages") {
            val wt = KNode.workerThreads
            expect(KNode.require(KNodeModuleId.WORKER_THREADS.specifier)).toBe(wt)
            expect(wt.isMainThread).toBe(true)
            expect(wt.threadId).toBe(0)

            val channel = wt.createMessageChannel()
            val receivedByPort2 = mutableListOf<Any?>()
            val receivedByPort1 = mutableListOf<Any?>()

            try {
                ConformanceLoopHelper.runCallbacks { _, finish ->
                    channel.port2.onMessage { msg ->
                        receivedByPort2.add(msg)
                        channel.port2.postMessage("ack:$msg")
                    }
                    channel.port1.onMessage { msg ->
                        receivedByPort1.add(msg)
                        if (receivedByPort1.size == 2) {
                            finish(null)
                        }
                    }
                    channel.port1.postMessage("one")
                    channel.port1.postMessage("two")
                }
            } finally {
                channel.dispose()
                expect(channel.isDisposed).toBe(true)
            }

            expect(receivedByPort2).toEqual(listOf("one", "two"))
            expect(receivedByPort1).toEqual(listOf("ack:one", "ack:two"))
        }

        it("runs isolated worker entrypoints with workerData and parentPort messaging") {
            val wt = KNode.workerThreads
            if (ConformancePlatformSupport.isBrowserSandbox || ConformancePlatformSupport.isIosSandbox) {
                expect { wt.createWorker("missing-worker") }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }
            if (KNodeProcess.platform == "js") {
                return@it
            }

            KNodeWorkerThreads.registerWorkerEntry("knode-conformance-echo") { data, port ->
                port.onMessage { msg ->
                    port.postMessage("worker($data):$msg")
                    if (msg == "stop") {
                        port.close()
                    }
                }
                0
            }

            var workerReply: Any? = null
            var exitCode = -1
            val worker = wt.createWorker(
                "knode-conformance-echo",
                KNodeWorkerOptions(workerData = "seed-9", name = "conformance-worker")
            )
            expect(worker.threadId).toBeGreaterThan(0)

            ConformanceLoopHelper.runCallbacks { _, finish ->
                worker.onError { err -> finish(err) }
                worker.onMessage { msg ->
                    workerReply = msg
                }
                worker.onExit { code ->
                    exitCode = code
                    finish(null)
                }
                worker.onOnline {
                    worker.postMessage("stop")
                }
            }

            expect(workerReply).toBe("worker(seed-9):stop")
            expect(exitCode).toBe(0)
        }
    }
}
