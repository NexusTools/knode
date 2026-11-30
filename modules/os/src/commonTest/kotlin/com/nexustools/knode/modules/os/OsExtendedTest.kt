package com.nexustools.knode.modules.os

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.runtime.KNodeModuleId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OsExtendedTest {
    @Test
    fun networkAddressFormattingCoversIpv4Ipv6CidrAndMac() {
        assertEquals("0.0.0.0", OsNetworkAddressFormatting.ipv4PrefixToNetmask(0))
        assertEquals("255.0.0.0", OsNetworkAddressFormatting.ipv4PrefixToNetmask(8))
        assertEquals("255.255.255.0", OsNetworkAddressFormatting.ipv4PrefixToNetmask(24))
        assertEquals("255.255.255.255", OsNetworkAddressFormatting.ipv4PrefixToNetmask(32))
        assertEquals("0.0.0.0", OsNetworkAddressFormatting.ipv4PrefixToNetmask(-3))
        assertEquals("255.255.255.255", OsNetworkAddressFormatting.ipv4PrefixToNetmask(99))

        assertEquals(0, OsNetworkAddressFormatting.ipv4NetmaskToPrefix(byteArrayOf(0, 0, 0, 0)))
        assertEquals(9, OsNetworkAddressFormatting.ipv4NetmaskToPrefix(byteArrayOf(255.toByte(), 128.toByte(), 0, 0)))
        assertEquals(24, OsNetworkAddressFormatting.ipv4NetmaskToPrefix(byteArrayOf(255.toByte(), 255.toByte(), 255.toByte(), 0)))
        assertEquals(32, OsNetworkAddressFormatting.ipv4NetmaskToPrefix(byteArrayOf(255.toByte(), 255.toByte(), 255.toByte(), 255.toByte())))

        assertEquals("::", OsNetworkAddressFormatting.ipv6PrefixToNetmask(0))
        assertEquals("ffff:ffff:ffff:ffff::", OsNetworkAddressFormatting.ipv6PrefixToNetmask(64))
        assertEquals("ffff:ffff:ffff:ffff:ffff:ffff:ffff:ffff", OsNetworkAddressFormatting.ipv6PrefixToNetmask(128))
        assertEquals("::", OsNetworkAddressFormatting.ipv6PrefixToNetmask(-1))

        assertEquals("00:00:00:00:00:00", OsNetworkAddressFormatting.formatMac(null))
        assertEquals("00:00:00:00:00:00", OsNetworkAddressFormatting.formatMac(ByteArray(0)))
        assertEquals("00:1a:2b:3c:4d:5e", OsNetworkAddressFormatting.formatMac(byteArrayOf(0x00, 0x1A, 0x2B, 0x3C, 0x4D, 0x5E)))
        assertEquals(
            "01:02:03:04:05:06:07:08",
            OsNetworkAddressFormatting.formatMac(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10))
        )

        assertEquals("192.168.1.42", OsNetworkAddressFormatting.formatIpv4Bytes(byteArrayOf(0, 192.toByte(), 168.toByte(), 1, 42), offset = 1))
        val loopbackBytes = ByteArray(16).apply { this[15] = 1 }
        assertEquals("::1", OsNetworkAddressFormatting.formatIpv6Bytes(loopbackBytes))
        assertEquals("2001:db8:0:1:2:3:4:5", OsNetworkAddressFormatting.formatIpv6Hextets(intArrayOf(0x2001, 0x0db8, 0, 1, 2, 3, 4, 5)))
        assertEquals("fe80::1", OsNetworkAddressFormatting.formatIpv6Hextets(intArrayOf(0xfe80, 0, 0, 0, 0, 0, 0, 1)))
    }

    @Test
    fun osMetadataNetworkInterfacesAndPriorityValidationWork() {
        val arch = try {
            KNodeOs.arch()
        } catch (err: KNodeModuleNotEnabledException) {
            assertEquals(KNodeModuleId.OS, err.moduleId)
            return
        }
        assertTrue(arch.isNotBlank())
        assertTrue(KNodeOs.type().isNotBlank())
        assertTrue(KNodeOs.release().isNotBlank())
        assertTrue(KNodeOs.version().isNotBlank())
        assertTrue(KNodeOs.machine().isNotBlank())
        assertTrue(KNodeOs.eol == "\n" || KNodeOs.eol == "\r\n")
        assertTrue(KNodeOs.devNull.isNotBlank())

        val ifaces = KNodeOs.networkInterfaces()
        assertTrue(ifaces.isNotEmpty())
        val allAddrs = ifaces.values.flatten()
        assertTrue(allAddrs.any { it.family == "IPv4" || it.family == "IPv6" })

        try {
            val prio = KNodeOs.getPriority(0)
            assertTrue(prio in -20..19)
        } catch (_: KNodeUnsupportedCapabilityException) {
            // Acceptable on restricted platforms
        }

        // Invalid pid / out-of-range priority validation
        try {
            KNodeOs.getPriority(-1)
        } catch (err: KNodeSystemException) {
            assertEquals("ESRCH", err.code)
        } catch (_: KNodeUnsupportedCapabilityException) {
        }

        try {
            KNodeOs.setPriority(0, -21)
        } catch (err: KNodeException) {
            assertEquals("ERR_OUT_OF_RANGE", err.code)
        }
        try {
            KNodeOs.setPriority(0, 20)
        } catch (err: KNodeException) {
            assertEquals("ERR_OUT_OF_RANGE", err.code)
        }
    }
}
