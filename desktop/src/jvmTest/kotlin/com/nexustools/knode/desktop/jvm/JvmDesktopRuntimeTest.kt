package com.nexustools.knode.desktop.jvm

import com.nexustools.knode.runtime.KNodeProcess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JvmDesktopRuntimeTest {
    @Test
    fun desktopJvmRuntimeInstallsAndResolvesStandardDirectories() {
        JvmDesktopRuntime.install()
        assertTrue(JvmDesktopRuntime.isInstalled)
        assertTrue(KNodeProcess.pid > 0)
        assertTrue(KNodeProcess.cwd().isNotEmpty())
        assertTrue(KNodeProcess.hrtimeNanos() > 0L)
        assertTrue(JvmDesktopRuntime.userHomeDirectory().isNotBlank())
        assertTrue(JvmDesktopRuntime.tempDirectory().isNotBlank())
        assertTrue(JvmDesktopRuntime.appDataDirectory("knode-test").contains("knode-test"))
        assertTrue(JvmDesktopRuntime.configDirectory("knode-test").contains("knode-test"))
        assertTrue(JvmDesktopRuntime.cacheDirectory("knode-test").contains("knode-test"))

        val loop = JvmDesktopRuntime.createEventLoop()
        var ran = false
        loop.withCurrent {
            loop.setTimeout(5L) {
                ran = true
                loop.stop(0)
            }
        }
        assertEquals(0, loop.run())
        assertTrue(ran)
    }
}
