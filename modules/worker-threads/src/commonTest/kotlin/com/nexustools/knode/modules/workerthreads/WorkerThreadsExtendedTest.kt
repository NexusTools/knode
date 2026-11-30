package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.api.KNodeMessagePort
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeWorkerOptions
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkerThreadsExtendedTest {
    private val registeredEntries = mutableListOf<String>()

    @AfterTest
    fun tearDown() {
        for (name in registeredEntries) {
            KNodeWorkerThreads.unregisterWorkerEntry(name)
        }
        registeredEntries.clear()
    }

    private fun registerTempEntry(name: String, fn: (Any?, KNodeMessagePort) -> Int) {
        registeredEntries.add(name)
        KNodeWorkerThreads.registerWorkerEntry(name, fn)
    }

    @Test
    fun messageChannelQueuesBeforeStartSupportsRefUnrefAndClosesCleanly() {
        val loop = KNodeEventLoop.current()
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

        assertEquals(listOf<Any?>("queued-1", "queued-2"), received)
        assertTrue(p1Closed)
        assertTrue(p2Closed)
        assertTrue(channel.isDisposed)
        // Post after close is ignored cleanly
        p1.postMessage("ignored")
        channel.dispose()
    }

    @Test
    fun workerHandlesErrorsTerminationOnlineEventAndEntryRegistry() {
        if (!KNodeWorkerThreads.isNativeBackend()) {
            return
        }
        assertNull(KNodeWorkerThreads.parentPort)
        assertNull(KNodeWorkerThreads.workerData)
        assertTrue(KNodeWorkerThreads.isMainThread)

        val loop = KNodeEventLoop.current()

        // 1. Missing worker entrypoint emits error & exits with code 1
        var missingErr: Throwable? = null
        var missingExit = -1
        loop.withCurrent {
            val missingWorker = KNodeWorkerThreads.createWorker("unregistered-entry-xyz")
            assertNull(missingWorker.stdin)
            missingWorker.onError { missingErr = it }
            missingWorker.onExit { missingExit = it }
        }
        loop.run()
        assertEquals("ERR_MODULE_NOT_FOUND", (missingErr as? KNodeException)?.code)
        assertEquals(1, missingExit)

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
        assertEquals("worker boom", thrownErr?.message)
        assertEquals(1, thrownExit)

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
        assertTrue(onlineFired)
        assertTrue(ticks.isNotEmpty())
        assertEquals(1, termExitCode)
        assertEquals(1, resolvedTermCode)
        assertTrue(workerRef!!.isDisposed)

        // Calling terminate() after worker already exited resolves immediately with exitCode
        loop.withCurrent {
            workerRef!!.terminate().then { secondTermCode = it }
        }
        loop.run()
        assertEquals(1, secondTermCode)
        assertNotNull(WorkerEntryRegistry.find("interval-worker"))
        WorkerEntryRegistry.unregister("interval-worker")
        assertNull(WorkerEntryRegistry.find("interval-worker"))
    }
}
