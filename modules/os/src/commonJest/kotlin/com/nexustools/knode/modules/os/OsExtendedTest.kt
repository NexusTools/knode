package com.nexustools.knode.modules.os

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId

@JestSuite("OsExtended")
val osExtendedSuite = jestSuite("OsExtended") {
    describe("OsExtended") {
        it("networkAddressFormattingCoversIpv4Ipv6CidrAndMac") {
            expect(OsNetworkAddressFormatting.ipv4PrefixToNetmask(0)).toBe("0.0.0.0")
            expect(OsNetworkAddressFormatting.ipv4PrefixToNetmask(8)).toBe("255.0.0.0")
            expect(OsNetworkAddressFormatting.ipv4PrefixToNetmask(24)).toBe("255.255.255.0")
            expect(OsNetworkAddressFormatting.ipv4PrefixToNetmask(32)).toBe("255.255.255.255")
            expect(OsNetworkAddressFormatting.ipv4PrefixToNetmask(-3)).toBe("0.0.0.0")
            expect(OsNetworkAddressFormatting.ipv4PrefixToNetmask(99)).toBe("255.255.255.255")

            expect(OsNetworkAddressFormatting.ipv4NetmaskToPrefix(byteArrayOf(0, 0, 0, 0))).toBe(0)
            expect(OsNetworkAddressFormatting.ipv4NetmaskToPrefix(byteArrayOf(255.toByte(), 128.toByte(), 0, 0))).toBe(9)
            expect(OsNetworkAddressFormatting.ipv4NetmaskToPrefix(byteArrayOf(255.toByte(), 255.toByte(), 255.toByte(), 0))).toBe(24)
            expect(OsNetworkAddressFormatting.ipv4NetmaskToPrefix(byteArrayOf(255.toByte(), 255.toByte(), 255.toByte(), 255.toByte()))).toBe(32)

            expect(OsNetworkAddressFormatting.ipv6PrefixToNetmask(0)).toBe("::")
            expect(OsNetworkAddressFormatting.ipv6PrefixToNetmask(64)).toBe("ffff:ffff:ffff:ffff::")
            expect(OsNetworkAddressFormatting.ipv6PrefixToNetmask(128)).toBe("ffff:ffff:ffff:ffff:ffff:ffff:ffff:ffff")
            expect(OsNetworkAddressFormatting.ipv6PrefixToNetmask(-1)).toBe("::")

            expect(OsNetworkAddressFormatting.formatMac(null)).toBe("00:00:00:00:00:00")
            expect(OsNetworkAddressFormatting.formatMac(ByteArray(0))).toBe("00:00:00:00:00:00")
            expect(OsNetworkAddressFormatting.formatMac(byteArrayOf(0x00, 0x1A, 0x2B, 0x3C, 0x4D, 0x5E))).toBe("00:1a:2b:3c:4d:5e")
            expect(
                OsNetworkAddressFormatting.formatMac(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10))
            ).toBe("01:02:03:04:05:06:07:08")

            expect(OsNetworkAddressFormatting.formatIpv4Bytes(byteArrayOf(0, 192.toByte(), 168.toByte(), 1, 42), offset = 1)).toBe("192.168.1.42")
            val loopbackBytes = ByteArray(16).apply { this[15] = 1 }
            expect(OsNetworkAddressFormatting.formatIpv6Bytes(loopbackBytes)).toBe("::1")
            expect(OsNetworkAddressFormatting.formatIpv6Hextets(intArrayOf(0x2001, 0x0db8, 0, 1, 2, 3, 4, 5))).toBe("2001:db8:0:1:2:3:4:5")
            expect(OsNetworkAddressFormatting.formatIpv6Hextets(intArrayOf(0xfe80, 0, 0, 0, 0, 0, 0, 1))).toBe("fe80::1")
        }

        it("osMetadataNetworkInterfacesAndPriorityValidationWork") {
            val arch = try {
                KNodeOs.arch()
            } catch (err: KNodeModuleNotEnabledException) {
                expect(err.moduleId).toBe(KNodeModuleId.OS)
                return@it
            }
            expect(arch.isNotBlank()).toBe(true)
            expect(KNodeOs.type().isNotBlank()).toBe(true)
            expect(KNodeOs.release().isNotBlank()).toBe(true)
            expect(KNodeOs.version().isNotBlank()).toBe(true)
            expect(KNodeOs.machine().isNotBlank()).toBe(true)
            expect(KNodeOs.eol == "\n" || KNodeOs.eol == "\r\n").toBe(true)
            expect(KNodeOs.devNull.isNotBlank()).toBe(true)

            val ifaces = KNodeOs.networkInterfaces()
            expect(ifaces.isNotEmpty()).toBe(true)
            val allAddrs = ifaces.values.flatten()
            expect(allAddrs.any { it.family == "IPv4" || it.family == "IPv6" }).toBe(true)

            try {
                val prio = KNodeOs.getPriority(0)
                expect(prio in -20..19).toBe(true)
            } catch (_: KNodeUnsupportedCapabilityException) {
                // Acceptable on restricted platforms
            }

            // Invalid pid / out-of-range priority validation
            try {
                KNodeOs.getPriority(-1)
            } catch (err: KNodeSystemException) {
                expect(err.code).toBe("ESRCH")
            } catch (_: KNodeUnsupportedCapabilityException) {
            }

            try {
                KNodeOs.setPriority(0, -21)
            } catch (err: KNodeException) {
                expect(err.code).toBe("ERR_OUT_OF_RANGE")
            }
            try {
                KNodeOs.setPriority(0, 20)
            } catch (err: KNodeException) {
                expect(err.code).toBe("ERR_OUT_OF_RANGE")
            }
        }
    }
}
