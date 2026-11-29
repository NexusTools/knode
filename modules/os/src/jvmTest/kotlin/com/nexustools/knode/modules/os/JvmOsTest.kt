package com.nexustools.knode.modules.os

import com.nexustools.knode.jvm.KNodeJvmRuntime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JvmOsTest {
    @Test
    fun jvmEnumeratesNetworkInterfacesAndPriority() {
        KNodeJvmRuntime.install()
        val ifaces = KNodeOs.networkInterfaces()
        assertTrue(ifaces.isNotEmpty())
        val prio = KNodeOs.getPriority(0)
        assertTrue(prio in -20..19)
        assertTrue(KNodeOs.cpus().isNotEmpty())
        if (KNodeOs.platform() == "win32") {
            assertEquals("\r\n", KNodeOs.eol)
        } else {
            assertEquals("\n", KNodeOs.eol)
        }
    }
}
