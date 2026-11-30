package com.nexustools.knode.desktop.jvm

import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class JvmDesktopRuntimeTest {
    @Test
    fun desktopJvmRuntimeInstallsAndResolvesStandardDirectories() {
        val prevLazy = KNodeModuleRegistry.lazyDynamicLoadingEnabled
        try {
            JvmDesktopRuntime.install(lazyDynamicLoading = true)
            assertTrue(JvmDesktopRuntime.isInstalled)
            assertTrue(KNodeModuleRegistry.lazyDynamicLoadingEnabled)
            assertSame(JvmDesktopRuntime.eventLoopHook, com.nexustools.knode.jvm.KNodeJvmRuntime.eventLoopHook)
            assertSame(JvmDesktopRuntime.processBackend, com.nexustools.knode.jvm.KNodeJvmRuntime.processBackend)

            assertTrue(KNodeProcess.pid > 0)
            assertTrue(KNodeProcess.cwd().isNotEmpty())
            assertTrue(KNodeProcess.hrtimeNanos() > 0L)
            assertTrue(JvmDesktopRuntime.userHomeDirectory().isNotBlank())
            assertTrue(JvmDesktopRuntime.tempDirectory().isNotBlank())
            assertTrue(JvmDesktopRuntime.appDataDirectory("knode-test").contains("knode-test"))
            assertTrue(JvmDesktopRuntime.configDirectory("knode-test").contains("knode-test"))
            assertTrue(JvmDesktopRuntime.cacheDirectory("knode-test").contains("knode-test"))
            assertTrue(JvmDesktopRuntime.appDataDirectory("   ").contains("knode"))
            assertTrue(JvmDesktopRuntime.configDirectory("").contains("knode"))
            assertTrue(JvmDesktopRuntime.cacheDirectory("").contains("knode"))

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
        } finally {
            KNodeModuleRegistry.lazyDynamicLoadingEnabled = prevLazy
        }
    }

    @Test
    fun standardDirectoryResolutionCoversMacOsLinuxAndBlankPropertyFallbacks() {
        val origOs = System.getProperty("os.name")
        val origHome = System.getProperty("user.home")
        val origTmp = System.getProperty("java.io.tmpdir")
        try {
            // macOS branches
            System.setProperty("os.name", "Mac OS X")
            System.setProperty("user.home", "/Users/knode")
            assertTrue(JvmDesktopRuntime.appDataDirectory("demo").endsWith("Library/Application Support/demo".replace('/', java.io.File.separatorChar)))
            assertEquals(JvmDesktopRuntime.appDataDirectory("demo"), JvmDesktopRuntime.configDirectory("demo"))
            assertTrue(JvmDesktopRuntime.cacheDirectory("demo").endsWith("Library/Caches/demo".replace('/', java.io.File.separatorChar)))

            // Linux / XDG branches
            System.setProperty("os.name", "Linux")
            val linuxApp = JvmDesktopRuntime.appDataDirectory("demo")
            val linuxCfg = JvmDesktopRuntime.configDirectory("demo")
            val linuxCache = JvmDesktopRuntime.cacheDirectory("demo")
            assertTrue(linuxApp.endsWith("demo"))
            assertTrue(linuxCfg.endsWith("demo"))
            assertTrue(linuxCache.endsWith("demo"))

            // Blank system property fallbacks for userHomeDirectory and tempDirectory
            System.setProperty("user.home", "   ")
            System.setProperty("java.io.tmpdir", "   ")
            assertTrue(JvmDesktopRuntime.userHomeDirectory().isNotBlank())
            assertTrue(JvmDesktopRuntime.tempDirectory().isNotBlank())
        } finally {
            if (origOs != null) System.setProperty("os.name", origOs) else System.clearProperty("os.name")
            if (origHome != null) System.setProperty("user.home", origHome) else System.clearProperty("user.home")
            if (origTmp != null) System.setProperty("java.io.tmpdir", origTmp) else System.clearProperty("java.io.tmpdir")
        }
    }
}
