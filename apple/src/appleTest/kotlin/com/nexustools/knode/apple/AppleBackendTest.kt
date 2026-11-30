@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.apple

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeProcess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppleBackendTest {
    @Test
    fun appleRuntimeProcessBackendAndSecureRandomOperate() {
        AppleRuntime.install()
        assertTrue(AppleRuntime.isInstalled)
        assertEquals("darwin", KNodeProcess.platform)
        assertTrue(KNodeProcess.pid > 0)
        assertTrue(KNodeProcess.cwd().isNotEmpty())
        assertTrue(KNodeProcess.hrtimeNanos() > 0L)
        assertTrue(KNodeProcess.memoryUsage().rss > 0L)

        val randomA = AppleSecureRandom.nextBytes(32)
        val randomB = AppleSecureRandom.nextBytes(32)
        assertEquals(32, randomA.size)
        assertFalse(randomA.contentEquals(randomB))

        assertTrue(KNodeProcess.stdin is AppleFdReadable)
        assertTrue(KNodeProcess.stdout is AppleFdWritable)
        assertTrue(KNodeProcess.stderr is AppleFdWritable)
        assertTrue(KNodeProcess.stdout.isWritable)
        var drainCount = 0
        val disp = KNodeProcess.stdout.onDrain { drainCount++ }
        KNodeProcess.stdout.flush()
        assertEquals(1, drainCount)
        disp.dispose()
    }

    @Test
    fun appleEventLoopHookHandlesTimersAndWakeups() {
        val hook = AppleEventLoopHook()
        try {
            val loop = KNodeEventLoop(hook = hook)
            var fired = false
            loop.withCurrent {
                loop.setTimeout(5L) {
                    fired = true
                    loop.stop(0)
                }
            }
            assertEquals(0, loop.run())
            assertTrue(fired)
        } finally {
            hook.close()
        }
    }
}
