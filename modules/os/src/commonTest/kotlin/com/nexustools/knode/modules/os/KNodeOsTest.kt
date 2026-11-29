package com.nexustools.knode.modules.os

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeOsTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun reportsRealHostMetricsWhenPlatformSupported() {
        val platform = try {
            KNodeOs.platform()
        } catch (err: KNodeModuleNotEnabledException) {
            assertEquals(KNodeModuleId.OS, err.moduleId)
            assertFailsWith<KNodeModuleNotEnabledException> {
                KNodeOs.hostname()
            }
            return
        }

        assertTrue(platform.isNotBlank())
        assertTrue(KNodeOs.hostname().isNotBlank())
        assertTrue(KNodeOs.homedir().isNotBlank())
        assertTrue(KNodeOs.tmpdir().isNotBlank())
        assertTrue(KNodeOs.totalmem() > 0L)
        assertTrue(KNodeOs.freemem() >= 0L)
        assertTrue(KNodeOs.uptime() >= 0.0)
        assertEquals(3, KNodeOs.loadavg().size)
        val cpus = KNodeOs.cpus()
        assertTrue(cpus.isNotEmpty())
        assertTrue(cpus.first().model.isNotBlank())
        val user = KNodeOs.userInfo()
        assertTrue(user.homedir.isNotBlank())
        val endian = KNodeOs.endianness()
        assertTrue(endian == KNodeByteOrder.LITTLE_ENDIAN || endian == KNodeByteOrder.BIG_ENDIAN)

        KNodeModuleRegistry.registerProvider(KNodeOsModuleProvider)
        assertSame(KNodeOs, KNode.os)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.OS))
    }
}
