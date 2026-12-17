package com.nexustools.knode.mobile.android

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files

@JestSuite("KNodeAndroidRuntime")
val knodeAndroidRuntimeSuite = jestSuite("KNodeAndroidRuntime") {
    describe("KNodeAndroidRuntime") {
        it("androidProcessBackendAndUninitializedGuardBehaveCleanly") {
            var caught: KNodeException? = null
            try {
                KNodeAndroidRuntime.requireApplicationContext()
            } catch (err: KNodeException) {
                caught = err
            }
            expect(caught).toBeNotNull()
            expect(caught!!.code).toBe("ERR_ANDROID_UNINITIALIZED")
            expect(KNodeAndroidRuntime.applicationContextOrNull()).toBeNull()

            val backend = KNodeAndroidProcessBackend(contextProvider = { null })
            expect(backend.platform).toBe("android")
            expect(backend.pid).toBeGreaterThan(0)
            expect(backend.cwd().isNotEmpty()).toBe(true)
            expect(backend.hrtimeNanos()).toBeGreaterThan(0L)
            expect(backend.memoryUsage().heapTotal).toBeGreaterThan(0L)
            expect(backend.filesDir()).toBeNull()
            expect(backend.cacheDir()).toBeNull()
            expect(backend.noBackupFilesDir()).toBeNull()
            expect(backend.externalFilesDir()).toBeNull()
            expect(backend.packageName()).toBe("")
            expect(backend.nativeLibraryDir()).toBe("")

            // Exercise Context directory getters, cache invalidation, chdir override, and Dalvik/Android runtime branch
            val dirA = Files.createTempDirectory("knode-android-a").toFile()
            val dirB = Files.createTempDirectory("knode-android-b").toFile()
            try {
                var activeDir = dirA
                val richContext: Context = object : ContextWrapper(null) {
                    override fun getApplicationContext(): Context = this
                    override fun getFilesDir(): File = activeDir
                    override fun getCacheDir(): File = File(activeDir, "cache")
                    override fun getNoBackupFilesDir(): File = File(activeDir, "nobackup")
                    override fun getExternalFilesDir(type: String?): File = File(activeDir, type ?: "ext")
                    override fun getPackageName(): String = "com.example.rich"
                    override fun getApplicationInfo(): ApplicationInfo =
                        ApplicationInfo().apply { nativeLibraryDir = "/data/app/lib/arm64" }
                }
                val richBackend = KNodeAndroidProcessBackend { richContext }
                expect(richBackend.cwd()).toBe(dirA.canonicalPath)
                expect(richBackend.cwd()).toBe(dirA.canonicalPath) // cache hit
                activeDir = dirB
                expect(richBackend.cwd()).toBe(dirB.canonicalPath) // cache miss on changed path
                expect(richBackend.filesDir()).toBe(dirB)
                expect(richBackend.cacheDir()?.name).toBe("cache")
                expect(richBackend.noBackupFilesDir()?.name).toBe("nobackup")
                expect(richBackend.externalFilesDir("docs")?.name).toBe("docs")
                expect(richBackend.packageName()).toBe("com.example.rich")
                expect(richBackend.nativeLibraryDir()).toBe("/data/app/lib/arm64")

                richBackend.chdir(dirA.absolutePath)
                expect(richBackend.cwd()).toBe(dirA.canonicalPath)

                val origVm = System.getProperty("java.vm.name")
                val origRt = System.getProperty("java.runtime.name")
                try {
                    System.setProperty("java.vm.name", "Dalvik")
                    expect(richBackend.memoryUsage().external).toBeGreaterThanOrEqual(0L)
                    System.setProperty("java.vm.name", "HotSpot")
                    System.setProperty("java.runtime.name", "Android Runtime")
                    expect(richBackend.memoryUsage().external).toBeGreaterThanOrEqual(0L)
                } finally {
                    if (origVm != null) System.setProperty("java.vm.name", origVm) else System.clearProperty("java.vm.name")
                    if (origRt != null) System.setProperty("java.runtime.name", origRt) else System.clearProperty("java.runtime.name")
                }
            } finally {
                dirA.deleteRecursively()
                dirB.deleteRecursively()
            }
        }

        it("androidRuntimeInitAutoPumpsDefaultLoopTimersAndPromisesWithoutCallingRun") {
            val tempDir = Files.createTempDirectory("knode-android-runtime-test").toFile()
            val testContext: Context = object : ContextWrapper(null) {
                override fun getApplicationContext(): Context? = null
                override fun getFilesDir(): File = tempDir
                override fun getCacheDir(): File = tempDir
                override fun getPackageName(): String = "com.nexustools.knode.mobile.test"
            }

            val prevLazy = KNodeModuleRegistry.lazyDynamicLoadingEnabled
            try {
                KNodeAndroidRuntime.init(testContext, lazyDynamicLoading = true)
                expect(KNodeAndroidRuntime.isInitialized).toBe(true)
                expect(KNodeAndroidRuntime.requireApplicationContext()).toBe(testContext)
                expect(KNodeAndroidRuntime.mainDispatcher === Dispatchers.Main).toBe(true)
                expect(KNodeModuleRegistry.lazyDynamicLoadingEnabled).toBe(true)
                val dedicatedLoop = KNodeAndroidRuntime.createEventLoop()
                expect(dedicatedLoop.hook).toBe(KNodeAndroidRuntime.eventLoopHook)
                expect(KNodeEventLoop.default.isAutoPumpEnabled).toBe(true)
                val firstCwd = KNodeProcess.cwd()
                val secondCwd = KNodeProcess.cwd()
                expect(firstCwd).toBe(tempDir.canonicalPath)
                expect(secondCwd).toBe(firstCwd)

                withTimeout(10_000L) {
                    val timerResolvers = KNodePromise.withResolvers<String>(KNodeEventLoop.default)
                    KNodeEventLoop.default.setTimeout(15L) {
                        timerResolvers.resolve("android-timer-ok")
                    }
                    expect(timerResolvers.promise.await()).toBe("android-timer-ok")

                    val chained = KNodePromise.resolve(21, KNodeEventLoop.default)
                        .then { value -> value * 2 }
                        .await()
                    expect(chained).toBe(42)

                    val tickResolvers = KNodePromise.withResolvers<String>(KNodeEventLoop.default)
                    KNodeEventLoop.default.withCurrent {
                        KNodeProcess.nextTick {
                            tickResolvers.resolve("android-next-tick-ok")
                        }
                    }
                    expect(tickResolvers.promise.await()).toBe("android-next-tick-ok")
                }
            } finally {
                KNodeModuleRegistry.lazyDynamicLoadingEnabled = prevLazy
                KNodeAndroidRuntime.reset()
                tempDir.deleteRecursively()
            }
        }
    }
}
