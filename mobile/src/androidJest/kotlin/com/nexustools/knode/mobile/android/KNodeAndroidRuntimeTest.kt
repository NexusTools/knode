package com.nexustools.knode.mobile.android

import android.content.Context
import android.content.ContextWrapper
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeProcess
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
            expect(backend.packageName()).toBe("")
            expect(backend.nativeLibraryDir()).toBe("")
        }

        it("androidRuntimeInitAutoPumpsDefaultLoopTimersAndPromisesWithoutCallingRun") {
            val tempDir = Files.createTempDirectory("knode-android-runtime-test").toFile()
            val testContext: Context = object : ContextWrapper(null) {
                override fun getApplicationContext(): Context = this
                override fun getFilesDir(): File = tempDir
                override fun getCacheDir(): File = tempDir
                override fun getPackageName(): String = "com.nexustools.knode.mobile.test"
            }

            try {
                KNodeAndroidRuntime.init(testContext)
                expect(KNodeAndroidRuntime.isInitialized).toBe(true)
                expect(KNodeEventLoop.default.isAutoPumpEnabled).toBe(true)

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
                KNodeAndroidRuntime.reset()
                tempDir.deleteRecursively()
            }
        }
    }
}
