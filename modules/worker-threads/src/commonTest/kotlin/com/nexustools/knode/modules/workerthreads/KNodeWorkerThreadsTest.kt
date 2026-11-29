package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.KNode
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeWorkerOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeWorkerThreadsTest {
    @AfterTest
    fun tearDown() {
        KNodeWorkerThreads.unregisterWorkerEntry("echo-worker")
        KNodeModuleRegistry.clear()
    }

    @Test
    fun messageChannelAndWorkerThreadExecuteConcurrently() {
        KNodeModuleRegistry.registerProvider(KNodeWorkerThreadsModuleProvider)
        assertSame(KNodeWorkerThreads, KNode.workerThreads)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.WORKER_THREADS))

        if (!KNodeWorkerThreads.isNativeBackend()) {
            return
        }

        val loop = KNodeEventLoop.current()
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
        assertEquals(listOf<Any?>("hello", 42), received)

        assertTrue(KNodeWorkerThreads.isMainThread)
        assertEquals(0, KNodeWorkerThreads.threadId)

        KNodeWorkerThreads.registerWorkerEntry("echo-worker") { data, port ->
            assertFalse(KNodeWorkerThreads.isMainThread)
            assertTrue(KNodeWorkerThreads.threadId > 0)
            assertSame(port, KNodeWorkerThreads.parentPort)
            port.onMessage { incoming ->
                port.postMessage("worker:${data}:$incoming")
                port.close()
            }
            0
        }

        val workerLoop = KNodeEventLoop.current()
        val workerMessages = mutableListOf<Any?>()
        var exitedCode = -1
        workerLoop.withCurrent {
            val worker = KNodeWorkerThreads.createWorker("echo-worker", KNodeWorkerOptions(workerData = "init"))
            assertTrue(worker.threadId > 0)
            worker.onMessage { msg -> workerMessages.add(msg) }
            worker.onExit { code -> exitedCode = code }
            worker.postMessage("ping")
        }
        workerLoop.run()
        assertEquals(listOf<Any?>("worker:init:ping"), workerMessages)
        assertEquals(0, exitedCode)
    }
}
