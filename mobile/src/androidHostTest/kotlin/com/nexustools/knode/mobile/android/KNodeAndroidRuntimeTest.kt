package com.nexustools.knode.mobile.android

import com.nexustools.knode.exception.KNodeException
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
}
