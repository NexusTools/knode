package com.nexustools.knode.system.io

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.system.loop.KNodeSystemEventLoopDriver
import kotlin.test.Test
import kotlin.test.assertEquals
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
}
