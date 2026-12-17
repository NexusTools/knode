package com.nexustools.knode.desktop.jvm

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("JvmDesktopRuntime")
val jvmDesktopRuntimeSuite = jestSuite("JvmDesktopRuntime") {
    describe("JvmDesktopRuntime") {
        it("desktopJvmRuntimeInstallsAndResolvesStandardDirectories") {
            val prevLazy = KNodeModuleRegistry.lazyDynamicLoadingEnabled
            try {
                JvmDesktopRuntime.install()
                JvmDesktopRuntime.install(lazyDynamicLoading = true)
                expect(JvmDesktopRuntime.isInstalled).toBe(true)
                expect(KNodeModuleRegistry.lazyDynamicLoadingEnabled).toBe(true)
                expect(com.nexustools.knode.jvm.KNodeJvmRuntime.eventLoopHook).toBe(JvmDesktopRuntime.eventLoopHook)
                expect(com.nexustools.knode.jvm.KNodeJvmRuntime.processBackend).toBe(JvmDesktopRuntime.processBackend)

                expect(KNodeProcess.pid).toBeGreaterThan(0)
                expect(KNodeProcess.cwd().isNotEmpty()).toBe(true)
                expect(KNodeProcess.hrtimeNanos()).toBeGreaterThan(0L)
                expect(JvmDesktopRuntime.userHomeDirectory().isNotBlank()).toBe(true)
                expect(JvmDesktopRuntime.tempDirectory().isNotBlank()).toBe(true)
                expect(JvmDesktopRuntime.appDataDirectory("knode-test")).toContain("knode-test")
                expect(JvmDesktopRuntime.configDirectory("knode-test")).toContain("knode-test")
                expect(JvmDesktopRuntime.cacheDirectory("knode-test")).toContain("knode-test")
                expect(JvmDesktopRuntime.appDataDirectory("   ")).toContain("knode")
                expect(JvmDesktopRuntime.configDirectory("")).toContain("knode")
                expect(JvmDesktopRuntime.cacheDirectory("")).toContain("knode")

                val loop = JvmDesktopRuntime.createEventLoop()
                var ran = false
                loop.withCurrent {
                    loop.setTimeout(5L) {
                        ran = true
                        loop.stop(0)
                    }
                }
                expect(loop.run()).toBe(0)
                expect(ran).toBe(true)
            } finally {
                KNodeModuleRegistry.lazyDynamicLoadingEnabled = prevLazy
            }
        }

        it("standardDirectoryResolutionCoversMacOsLinuxAndBlankPropertyFallbacks") {
            val origOs = System.getProperty("os.name")
            val origHome = System.getProperty("user.home")
            val origTmp = System.getProperty("java.io.tmpdir")
            try {
                // macOS and Darwin branches
                System.setProperty("os.name", "Mac OS X")
                System.setProperty("user.home", "/Users/knode")
                val expectedMacApp = java.io.File(java.io.File("/Users/knode", "Library/Application Support"), "demo").absolutePath
                val expectedMacCache = java.io.File(java.io.File("/Users/knode", "Library/Caches"), "demo").absolutePath
                expect(JvmDesktopRuntime.appDataDirectory("demo")).toBe(expectedMacApp)
                expect(JvmDesktopRuntime.configDirectory("demo")).toBe(expectedMacApp)
                expect(JvmDesktopRuntime.cacheDirectory("demo")).toBe(expectedMacCache)

                System.setProperty("os.name", "Darwin")
                expect(JvmDesktopRuntime.appDataDirectory("demo")).toBe(expectedMacApp)
                expect(JvmDesktopRuntime.configDirectory("demo")).toBe(expectedMacApp)
                expect(JvmDesktopRuntime.cacheDirectory("demo")).toBe(expectedMacCache)

                // Windows branches
                System.setProperty("os.name", "Windows 11")
                expect(JvmDesktopRuntime.appDataDirectory("demo")).toContain("demo")
                expect(JvmDesktopRuntime.configDirectory("demo")).toBe(JvmDesktopRuntime.appDataDirectory("demo"))
                expect(JvmDesktopRuntime.cacheDirectory("demo")).toContain("Cache")

                // Linux / XDG branches
                System.setProperty("os.name", "Linux")
                val linuxApp = JvmDesktopRuntime.appDataDirectory("demo")
                val linuxCfg = JvmDesktopRuntime.configDirectory("demo")
                val linuxCache = JvmDesktopRuntime.cacheDirectory("demo")
                expect(linuxApp.endsWith("demo")).toBe(true)
                expect(linuxCfg.endsWith("demo")).toBe(true)
                expect(linuxCache.endsWith("demo")).toBe(true)

                // Blank system property fallbacks for userHomeDirectory and tempDirectory
                System.setProperty("user.home", "   ")
                System.setProperty("java.io.tmpdir", "   ")
                expect(JvmDesktopRuntime.userHomeDirectory().isNotBlank()).toBe(true)
                expect(JvmDesktopRuntime.tempDirectory().isNotBlank()).toBe(true)
            } finally {
                if (origOs != null) System.setProperty("os.name", origOs) else System.clearProperty("os.name")
                if (origHome != null) System.setProperty("user.home", origHome) else System.clearProperty("user.home")
                if (origTmp != null) System.setProperty("java.io.tmpdir", origTmp) else System.clearProperty("java.io.tmpdir")
            }
        }
    }
}
