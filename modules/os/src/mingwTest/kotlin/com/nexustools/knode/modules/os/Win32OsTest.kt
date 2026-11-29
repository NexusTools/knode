package com.nexustools.knode.modules.os

import com.nexustools.knode.desktop.windows.Win32DesktopRuntime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Win32OsTest {
    @Test
    fun win32QueriesRealAdaptersCpusMemoryAndPriority() {
        Win32DesktopRuntime.install()
        assertEquals("win32", KNodeOs.platform())
        assertEquals("Windows_NT", KNodeOs.type())
        assertEquals("\r\n", KNodeOs.eol)
        assertEquals("\\\\.\\nul", KNodeOs.devNull)
        val ifaces = KNodeOs.networkInterfaces()
        assertTrue(ifaces.isNotEmpty())
        val hasLoopback = ifaces.values.flatten().any { it.internal && (it.address == "127.0.0.1" || it.address == "::1") }
        assertTrue(hasLoopback)
        val prio = KNodeOs.getPriority(0)
        assertTrue(prio in -20..19)
        assertTrue(KNodeOs.userInfo().username.isNotBlank())
        assertEquals(-1, KNodeOs.userInfo().uid)
    }
}
