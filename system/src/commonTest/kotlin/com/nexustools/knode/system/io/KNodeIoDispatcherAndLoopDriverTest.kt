package com.nexustools.knode.system.io

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.system.loop.KNodeSystemEventLoopDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeIoDispatcherAndLoopDriverTest {
    @Test
    fun ioDispatcherExecutesWorkAndDrivesEventLoop() {
        val driver = KNodeSystemEventLoopDriver()
        var wakeups = 0
        val reg = driver.addWakeUpListener { wakeups++ }
        val loop = KNodeEventLoop(hook = driver)
        val dispatcher = KNodeIoDispatcher(maxWorkers = 4)

        var resolvedValue = ""
        loop.withCurrent {
            dispatcher.submit(loop) {
                "io-result-ok"
            }.then(onFulfilled = { value ->
                resolvedValue = value
                loop.stop(0)
            })
        }

        val exitCode = loop.run()
        assertEquals(0, exitCode)
        assertEquals("io-result-ok", resolvedValue)
        assertTrue(wakeups > 0)
        assertTrue(dispatcher.completedTasks >= 1L)

        reg.dispose()
        dispatcher.close()
    }

    @Test
    fun ioDispatcherRejectsInvalidWorkersHandlesFailuresAndTracksClosedState() {
        assertFailsWith<KNodeException> { KNodeIoDispatcher(maxWorkers = 0) }
        assertFailsWith<KNodeException> { KNodeIoDispatcher(maxWorkers = -2) }

        val driver = KNodeSystemEventLoopDriver()
        assertTrue(driver.currentTimeMillis() > 0L)
        assertTrue(driver.monotonicNanos() >= 0L)
        val reg = driver.addWakeUpListener {}
        driver.wakeUp()
        assertTrue(driver.wakeCount >= 1L)
        reg.dispose()
        reg.dispose()
        assertTrue(reg.isDisposed)

        val loop = KNodeEventLoop(hook = driver)
        val dispatcher = KNodeIoDispatcher(maxWorkers = 2)
        assertFalse(dispatcher.isClosed)
        assertSame(KNodeIoDispatcher.shared, KNodeIoDispatcher.shared)

        var submitErr: Throwable? = null
        var execSuccessErr: Throwable? = IllegalStateException("sentinel")
        var execFailErr: Throwable? = null

        loop.withCurrent {
            dispatcher.submit<String>(loop) {
                throw IllegalStateException("io-boom")
            }.catchError { err ->
                submitErr = err
                "recovered"
            }

            dispatcher.execute(
                eventLoop = loop,
                work = { },
                onComplete = { err -> execSuccessErr = err }
            )

            dispatcher.execute(
                eventLoop = loop,
                work = { throw IllegalArgumentException("exec-fail") },
                onComplete = { err ->
                    execFailErr = err
                    loop.stop(0)
                }
            )
        }

        loop.run()
        assertEquals("io-boom", submitErr?.message)
        assertEquals(null, execSuccessErr)
        assertEquals("exec-fail", execFailErr?.message)

        dispatcher.close()
        dispatcher.close() // idempotent
        assertTrue(dispatcher.isClosed)
        assertFailsWith<KNodeException> { dispatcher.submit(loop) { 1 } }
        assertFailsWith<KNodeException> { dispatcher.execute(loop, {}, {}) }
    }
}
