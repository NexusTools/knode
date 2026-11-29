@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.desktop.windows

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeProcess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Win32BackendTest {
    @Test
    fun processBackendAndErrorTranslatorWorkAgainstRealWin32Apis() {
        Win32DesktopRuntime.install()
        assertTrue(Win32DesktopRuntime.isInstalled)
        assertEquals("win32", KNodeProcess.platform)
        assertTrue(KNodeProcess.pid > 0)
        assertTrue(KNodeProcess.cwd().isNotEmpty())
        assertTrue(KNodeProcess.execPath.isNotEmpty())
        assertTrue(KNodeProcess.hrtimeNanos() > 0L)

        val mem = KNodeProcess.memoryUsage()
        assertTrue(mem.rss > 0L)

        KNodeProcess.env["KNODE_WIN32_TEST"] = "active"
        assertEquals("active", KNodeProcess.env["KNODE_WIN32_TEST"])
        KNodeProcess.env.remove("KNODE_WIN32_TEST")

        assertEquals("ENOENT", Win32ErrorTranslator.translate(2))
        assertEquals("EACCES", Win32ErrorTranslator.translate(5))
        assertFailsWith<KNodeSystemException> {
            KNodeProcess.chdir("Z:\\definitely_missing_knode_dir_987654")
        }
    }

    @Test
    fun dynamicLibraryLoaderAndIocpEventLoopHookOperate() {
        val kernel32 = Win32DynamicLibraryLoader.getModuleHandle("kernel32.dll")
        assertNotNull(kernel32)
        val proc = Win32DynamicLibraryLoader.getProcAddress(kernel32, "GetCurrentProcessId")
        assertNotNull(proc)

        val hook = Win32EventLoopHook()
        try {
            hook.wakeUp()
            assertTrue(hook.awaitIocpCompletion(500L))
            hook.armWaitableTimer(5L)
            assertTrue(hook.waitForTimer(1000L))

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
