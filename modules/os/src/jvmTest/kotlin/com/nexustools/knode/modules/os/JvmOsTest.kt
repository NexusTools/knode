package com.nexustools.knode.modules.os

import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jvm.KNodeJvmRuntime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class JvmOsTest {
    private inline fun withSystemProperty(key: String, value: String?, block: () -> Unit) {
        val prev = System.getProperty(key)
        try {
            if (value == null) System.clearProperty(key) else System.setProperty(key, value)
            block()
        } finally {
            if (prev == null) System.clearProperty(key) else System.setProperty(key, prev)
        }
    }

    @Test
    fun jvmEnumeratesNetworkInterfacesAndPriority() {
        KNodeJvmRuntime.install()
        val ifaces = KNodeOs.networkInterfaces()
        assertTrue(ifaces.isNotEmpty())
        val firstEntries = ifaces.values.flatten()
        assertTrue(firstEntries.isNotEmpty())
        assertTrue(firstEntries.any { it.mac.contains(':') && it.cidr?.contains('/') == true })

        val prio = KNodeOs.getPriority(0)
        assertTrue(prio in -20..19)
        val selfPid = ProcessHandle.current().pid().toInt()
        assertEquals(prio, KNodeOs.getPriority(selfPid))

        assertEquals("ESRCH", assertFailsWith<KNodeSystemException> { KNodeOs.getPriority(-5) }.code)
        assertEquals("ESRCH", assertFailsWith<KNodeSystemException> { KNodeOs.getPriority(999_999_999) }.code)

        assertEquals("ERR_OUT_OF_RANGE", assertFailsWith<KNodeException> { KNodeOs.setPriority(0, -21) }.code)
        assertEquals("ERR_OUT_OF_RANGE", assertFailsWith<KNodeException> { KNodeOs.setPriority(0, 20) }.code)
        assertEquals("ESRCH", assertFailsWith<KNodeSystemException> { KNodeOs.setPriority(-1, 0) }.code)
        assertEquals("ESRCH", assertFailsWith<KNodeSystemException> { KNodeOs.setPriority(999_999_999, 0) }.code)
        try {
            KNodeOs.setPriority(0, prio)
        } catch (_: KNodeUnsupportedCapabilityException) {
            // Expected on JDK < 22 without FFM native bridge
        }

        assertTrue(KNodeOs.cpus().isNotEmpty())
        if (KNodeOs.platform() == "win32") {
            assertEquals("\r\n", KNodeOs.eol)
            assertEquals("\\\\.\\nul", KNodeOs.devNull)
        } else {
            assertEquals("\n", KNodeOs.eol)
            assertEquals("/dev/null", KNodeOs.devNull)
        }
    }

    @Test
    fun jvmCommonOsSupportCoversArchMachineFallbacksAndProcHelpers() {
        KNodeJvmRuntime.install()
        assertTrue(JvmCommonOsSupport.hostname().isNotBlank())
        assertTrue(
            JvmCommonOsSupport.endianness() == KNodeByteOrder.LITTLE_ENDIAN ||
                JvmCommonOsSupport.endianness() == KNodeByteOrder.BIG_ENDIAN
        )

        val archCases = listOf(
            "amd64" to ("x64" to "x86_64"),
            "x86_64" to ("x64" to "x86_64"),
            "x64" to ("x64" to "x86_64"),
            "aarch64" to ("arm64" to "aarch64"),
            "arm64" to ("arm64" to "aarch64"),
            "x86" to ("ia32" to "i686"),
            "i386" to ("ia32" to "i686"),
            "i686" to ("ia32" to "i686"),
            "arm" to ("arm" to "armv7l"),
            "armv7l" to ("arm" to "armv7l"),
            "sparcv9" to ("sparcv9" to "sparcv9"),
            "" to ("unknown" to "unknown")
        )
        for ((propVal, expected) in archCases) {
            withSystemProperty("os.arch", propVal) {
                assertEquals(expected.first, JvmCommonOsSupport.normalizedArch(), "arch for '$propVal'")
                assertEquals(expected.second, JvmCommonOsSupport.normalizedMachine(), "machine for '$propVal'")
            }
        }

        // Empty user.home / java.io.tmpdir trigger env fallbacks cleanly
        assertTrue(JvmCommonOsSupport.homedir().isNotBlank())
        withSystemProperty("user.home", "") {
            assertTrue(JvmCommonOsSupport.homedir().isNotBlank())
        }
        assertTrue(JvmCommonOsSupport.tmpdir().isNotBlank())
        withSystemProperty("java.io.tmpdir", "") {
            assertTrue(JvmCommonOsSupport.tmpdir().isNotBlank())
        }
        withSystemProperty("java.io.tmpdir", "/") {
            assertEquals("/", JvmCommonOsSupport.tmpdir())
        }

        // Invoke /proc parsers (returns real metrics on Linux, null on Windows/macOS)
        JvmCommonOsSupport.readProcMemInfo()
        JvmCommonOsSupport.readProcUptime()
        JvmCommonOsSupport.readProcLoadAvg()
        JvmCommonOsSupport.readProcCpus()
        JvmCommonOsSupport.readSelfUidGid()
    }

    @Test
    fun jvmOsModuleCoversPlatformVariantsAndMetrics() {
        KNodeJvmRuntime.install()
        val platformCases = listOf(
            Triple("Windows 11", "win32", "Windows_NT"),
            Triple("Linux", "linux", "Linux"),
            Triple("Mac OS X", "darwin", "Darwin"),
            Triple("FreeBSD", "freebsd", "FreeBSD"),
            Triple("OpenBSD", "openbsd", "OpenBSD"),
            Triple("Plan9", "plan9", "Plan9"),
            Triple("", "unknown", "Unknown")
        )
        for ((osName, expectedPlatform, expectedType) in platformCases) {
            withSystemProperty("os.name", osName) {
                val mod = JvmOsModule()
                assertEquals(expectedPlatform, mod.platform())
                assertEquals(expectedType, mod.type())
                if (expectedPlatform == "win32") {
                    assertEquals("\r\n", mod.eol)
                    assertEquals("\\\\.\\nul", mod.devNull)
                } else {
                    assertEquals("\n", mod.eol)
                    assertEquals("/dev/null", mod.devNull)
                }
                assertTrue(mod.freemem() >= 0L)
                assertTrue(mod.totalmem() > 0L)
                assertTrue(mod.uptime() >= 0.0)
                assertEquals(3, mod.loadavg().size)
                assertTrue(mod.cpus().isNotEmpty())
                val user = mod.userInfo()
                assertNotNull(user.homedir)
                assertTrue(mod.arch().isNotBlank())
                assertTrue(mod.machine().isNotBlank())
                assertTrue(mod.hostname().isNotBlank())
                assertTrue(mod.homedir().isNotBlank())
                assertTrue(mod.tmpdir().isNotBlank())
            }
        }

        withSystemProperty("os.version", "") {
            val mod = JvmOsModule()
            assertEquals("", mod.release())
            assertEquals(System.getProperty("os.name").orEmpty(), mod.version())
        }
        withSystemProperty("os.version", "1.2.3") {
            val mod = JvmOsModule()
            assertEquals("1.2.3", mod.release())
            assertTrue(mod.version().endsWith(" 1.2.3"))
        }
        withSystemProperty("user.name", "") {
            assertNotNull(JvmOsModule().userInfo().username)
        }
    }
}
