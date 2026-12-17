package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleId

@JestSuite("WorkerThreadsEdge")
val workerThreadsEdgeSuite = jestSuite("WorkerThreadsEdge") {
    describe("MessagePort, MessageChannel, and KNodeWorkerThreadsModuleProvider") {
        it("exercises MessagePort start, queue drain, ref/unref, rebindLoop, and close semantics") {
            expect(KNodeWorkerThreadsModuleProvider.moduleId).toBe(KNodeModuleId.WORKER_THREADS)
            expect(KNodeWorkerThreadsModuleProvider.create()).toBe(KNodeWorkerThreads)

            val loop1 = KNodeEventLoop()
            val loop2 = KNodeEventLoop()
            val channel = MessageChannel(loop1 = loop1, loop2 = loop2)
            val p1 = channel.port1 as MessagePort
            val p2 = channel.port2 as MessagePort

            // Queue messages before start(), then drain after onMessage + start()
            p1.postMessage("queued-1")
            p1.postMessage("queued-2")

            // Rebind target loop while started & refHeld, then drain queued messages on loop1
            val p2Messages = mutableListOf<Any?>()
            var p1Closed = 0
            var p2Closed = 0
            p1.onClose { p1Closed++ }
            p2.onClose { p2Closed++ }
            val disp = p2.onMessage { msg ->
                p2Messages.add(msg)
                if (p2Messages.size == 2) {
                    p2.unref()
                }
            }

            p2.ref()
            p2.rebindLoop(loop1)
            p2.unref()
            p2.ref()
            loop2.run() // drains initial pre-rebind messages scheduled on loop2
            p2.unref()
            loop1.run()
            expect(p2Messages).toEqual(listOf("queued-1", "queued-2"))

            // Direct post while already started & bound to loop1 drains and closes cleanly
            p2.ref()
            p1.postMessage("live-3")
            loop1.runUntil(2_000L) { p2Messages.size >= 3 }
            expect(p2Messages).toEqual(listOf("queued-1", "queued-2", "live-3"))

            // Closing port1 notifies port2 peer cleanup & idempotent second close/dispose
            p1.dispose()
            p1.close()
            expect(p1.isDisposed).toBe(true)
            p1.postMessage("ignored-after-close")
            p2.close()
            p2.start() // start after closed is safe no-op
            loop1.run()
            expect(p1Closed).toBe(1)
            expect(p2Closed).toBe(1)
            disp.dispose()
        }
    }
}
