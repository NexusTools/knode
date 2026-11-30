@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.desktop.linux

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeProcess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LinuxBackendTest {
    @Test
    fun posixBackendAndEpollEventLoopHookOperate() {
        LinuxDesktopRuntime.install()
        assertTrue(LinuxDesktopRuntime.isInstalled)
        assertEquals("linux", KNodeProcess.platform)
        assertTrue(KNodeProcess.pid > 0)
        assertTrue(KNodeProcess.cwd().isNotEmpty())
        assertTrue(KNodeProcess.hrtimeNanos() > 0L)
        assertTrue(KNodeProcess.memoryUsage().rss > 0L)

        KNodeProcess.env["KNODE_LINUX_TEST"] = "active"
        assertEquals("active", KNodeProcess.env["KNODE_LINUX_TEST"])
        KNodeProcess.env.remove("KNODE_LINUX_TEST")

        assertEquals("ENOENT", PosixErrnoTranslator.translate(platform.posix.ENOENT))
        assertFailsWith<KNodeSystemException> {
            KNodeProcess.chdir("/definitely_missing_knode_dir_987654")
        }

        assertTrue(KNodeProcess.stdin is PosixFdReadable)
        assertTrue(KNodeProcess.stdout is PosixFdWritable)
        assertTrue(KNodeProcess.stderr is PosixFdWritable)
        assertTrue(KNodeProcess.stdout.isWritable)
        var drainCount = 0
        val disp = KNodeProcess.stdout.onDrain { drainCount++ }
        KNodeProcess.stdout.flush()
        assertEquals(1, drainCount)
        disp.dispose()

        val hook = LinuxEpollEventLoopHook()
        try {
            hook.wakeUp()
            assertTrue(hook.pollOnce(timeoutMs = 500) >= 1)
            hook.armTimer(5L)
            assertTrue(hook.pollOnce(timeoutMs = 1000) >= 1)

            val loop = KNodeEventLoop(hook = hook)
            var ran = false
            loop.withCurrent {
                loop.setTimeout(5L) {
                    ran = true
                    loop.stop(0)
                }
            }
            assertEquals(0, loop.run())
            assertTrue(ran)
        } finally {
            hook.close()
        }
    }
}
