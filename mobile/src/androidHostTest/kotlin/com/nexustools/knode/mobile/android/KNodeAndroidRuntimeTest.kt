package com.nexustools.knode.mobile.android

import android.content.Context
import android.content.ContextWrapper
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KNodeAndroidRuntimeTest {
    @Test
    fun androidProcessBackendAndUninitializedGuardBehaveCleanly() {
        val ex = assertFailsWith<KNodeException> {
            KNodeAndroidRuntime.requireApplicationContext()
        }
        assertEquals("ERR_ANDROID_UNINITIALIZED", ex.code)
        assertNull(KNodeAndroidRuntime.applicationContextOrNull())

        val backend = KNodeAndroidProcessBackend(contextProvider = { null })
        assertEquals("android", backend.platform)
        assertTrue(backend.pid > 0)
        assertTrue(backend.cwd().isNotEmpty())
        assertTrue(backend.hrtimeNanos() > 0L)
        assertTrue(backend.memoryUsage().heapTotal > 0L)
        assertEquals("", backend.packageName())
        assertEquals("", backend.nativeLibraryDir())
    }

    @Test
    fun androidRuntimeInitAutoPumpsDefaultLoopTimersAndPromisesWithoutCallingRun() {
        val tempDir = Files.createTempDirectory("knode-android-runtime-test").toFile()
        val testContext: Context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = tempDir
            override fun getCacheDir(): File = tempDir
            override fun getPackageName(): String = "com.nexustools.knode.mobile.test"
        }

        try {
            KNodeAndroidRuntime.init(testContext)
            assertTrue(KNodeAndroidRuntime.isInitialized)
            assertTrue(KNodeEventLoop.default.isAutoPumpEnabled)

            runBlocking {
                withTimeout(10_000L) {
                    val timerResolvers = KNodePromise.withResolvers<String>(KNodeEventLoop.default)
                    KNodeEventLoop.default.setTimeout(15L) {
                        timerResolvers.resolve("android-timer-ok")
                    }
                    assertEquals("android-timer-ok", timerResolvers.promise.await())

                    val chained = KNodePromise.resolve(21, KNodeEventLoop.default)
                        .then { value -> value * 2 }
                        .await()
                    assertEquals(42, chained)

                    val tickResolvers = KNodePromise.withResolvers<String>(KNodeEventLoop.default)
                    KNodeEventLoop.default.withCurrent {
                        KNodeProcess.nextTick {
                            tickResolvers.resolve("android-next-tick-ok")
                        }
                    }
                    assertEquals("android-next-tick-ok", tickResolvers.promise.await())
                }
            }
        } finally {
            KNodeAndroidRuntime.reset()
            tempDir.deleteRecursively()
        }
    }
}
