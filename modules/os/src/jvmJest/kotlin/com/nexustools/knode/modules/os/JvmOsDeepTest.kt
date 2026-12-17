package com.nexustools.knode.modules.os

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jvm.KNodeJvmRuntime
import com.nexustools.knode.runtime.KNodeModuleId

private inline fun withSysProp(key: String, value: String?, block: () -> Unit) {
    val prev = System.getProperty(key)
    try {
        if (value == null) System.clearProperty(key) else System.setProperty(key, value)
        block()
    } finally {
        if (prev == null) System.clearProperty(key) else System.setProperty(key, prev)
    }
}

@JestSuite("JvmOsDeep")
val jvmOsDeepSuite = jestSuite("JvmOsDeep") {
    describe("JvmOsDeep") {
        it("networkAddressFormattingAndProviderCoverAllEdgeBranches") {
            expect(KNodeOsModuleProvider.moduleId).toBe(KNodeModuleId.OS)
            expect(KNodeOsModuleProvider.create()).toBe(KNodeOs)

            expect(OsNetworkAddressFormatting.formatMac(null)).toBe("00:00:00:00:00:00")
            expect(OsNetworkAddressFormatting.formatMac(byteArrayOf(1, 2), 0)).toBe("00:00:00:00:00:00")
            expect(
                OsNetworkAddressFormatting.formatMac(
                    byteArrayOf(0x00, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88.toByte(), 0x99.toByte()),
                    10
                )
            ).toBe("00:11:22:33:44:55:66:77")

            expect(OsNetworkAddressFormatting.ipv4PrefixToNetmask(-5)).toBe("0.0.0.0")
            expect(OsNetworkAddressFormatting.ipv4PrefixToNetmask(0)).toBe("0.0.0.0")
            expect(OsNetworkAddressFormatting.ipv4PrefixToNetmask(24)).toBe("255.255.255.0")
            expect(OsNetworkAddressFormatting.ipv4PrefixToNetmask(32)).toBe("255.255.255.255")
            expect(OsNetworkAddressFormatting.ipv4PrefixToNetmask(40)).toBe("255.255.255.255")
            expect(OsNetworkAddressFormatting.ipv4NetmaskToPrefix(byteArrayOf(-1, -1, -1, 0))).toBe(24)
            expect(OsNetworkAddressFormatting.ipv4NetmaskToPrefix(byteArrayOf(-1, -1, -1, -1))).toBe(32)
            expect(OsNetworkAddressFormatting.formatIpv4Bytes(byteArrayOf(0, 127, 0, 0, 1), offset = 1)).toBe("127.0.0.1")

            expect(OsNetworkAddressFormatting.ipv6PrefixToNetmask(0)).toBe("::")
            expect(OsNetworkAddressFormatting.ipv6PrefixToNetmask(64)).toBe("ffff:ffff:ffff:ffff::")
            expect(OsNetworkAddressFormatting.ipv6PrefixToNetmask(128)).toBe("ffff:ffff:ffff:ffff:ffff:ffff:ffff:ffff")
            expect(
                OsNetworkAddressFormatting.formatIpv6Bytes(
                    byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
                )
            ).toBe("::1")
            expect(
                OsNetworkAddressFormatting.formatIpv6Bytes(
                    byteArrayOf(0x20, 0x01, 0x0d, 0xb8.toByte(), 0, 1, 0, 0, 0, 2, 0, 0, 0, 0, 0, 3)
                )
            ).toBe("2001:db8:1:0:2::3")
            expect(
                OsNetworkAddressFormatting.formatIpv6Hextets(intArrayOf(0xfe80, 0, 1, 2, 3, 4, 5, 6))
            ).toBe("fe80:0:1:2:3:4:5:6")
        }

        it("jvmWin32VariantAndPosixPriorityErrorsBehaveHonestly") {
            KNodeJvmRuntime.install()
            val selfPid = ProcessHandle.current().pid().toInt()
            expect(JvmCommonOsSupport.readSelfPid() == null || JvmCommonOsSupport.readSelfPid() == selfPid).toBe(true)

            // Windows variant without kernel32.dll on macOS/Linux falls back cleanly or delegates on real Windows
            withSysProp("os.name", "Windows 11") {
                expect(KNodeOs.platform()).toBe("win32")
                expect(KNodeOs.type()).toBe("Windows_NT")
                expect(KNodeOs.eol).toBe("\r\n")
                expect(KNodeOs.devNull).toBe("\\\\.\\nul")
                expect(KNodeOs.uptime() >= 0.0).toBe(true)
                expect(KNodeOs.freemem() >= 0L).toBe(true)
                expect(KNodeOs.totalmem() > 0L).toBe(true)
                expect(KNodeOs.cpus().isNotEmpty()).toBe(true)
                expect(KNodeOs.loadavg()).toEqual(listOf(0.0, 0.0, 0.0))
                expect(KNodeOs.userInfo().uid).toBe(-1)
                expect(KNodeOs.userInfo().shell).toBeNull()
                if (!System.getProperty("os.name").isNullOrEmpty()) {
                    try {
                        val p = KNodeOs.getPriority(0)
                        expect(p in -20..19).toBe(true)
                        KNodeOs.setPriority(0, p)
                    } catch (err: KNodeUnsupportedCapabilityException) {
                        expect(err.capability.startsWith("os.")).toBe(true)
                    }
                }
            }

            // Simulated Linux / BSD / Unknown host branches
            withSysProp("os.name", "Linux") {
                expect(KNodeOs.platform()).toBe("linux")
                expect(KNodeOs.type()).toBe("Linux")
                expect(KNodeOs.eol).toBe("\n")
                expect(KNodeOs.devNull).toBe("/dev/null")
                expect(KNodeOs.freemem() >= 0L).toBe(true)
                expect(KNodeOs.totalmem() > 0L).toBe(true)
                expect(KNodeOs.uptime() >= 0.0).toBe(true)
                expect(KNodeOs.loadavg().size).toBe(3)
                expect(KNodeOs.cpus().isNotEmpty()).toBe(true)
                expect(KNodeOs.userInfo().username).not.toBeNull()
            }
            withSysProp("os.name", "FreeBSD") {
                expect(KNodeOs.platform()).toBe("freebsd")
                expect(KNodeOs.type()).toBe("FreeBSD")
            }
            withSysProp("os.name", "OpenBSD") {
                expect(KNodeOs.platform()).toBe("openbsd")
                expect(KNodeOs.type()).toBe("OpenBSD")
            }
            withSysProp("os.name", "") {
                expect(KNodeOs.platform()).toBe("unknown")
                expect(KNodeOs.type()).toBe("Unknown")
            }

            // Custom KNodeProcessBackend env fallbacks for homedir, tmpdir, hostname, userInfo, and cpus
            try {
                com.nexustools.knode.runtime.KNodeProcess.resetBackend()
                com.nexustools.knode.runtime.KNodeProcess.env["USERPROFILE"] = "/win/home"
                com.nexustools.knode.runtime.KNodeProcess.env["TEMP"] = "/win/temp/"
                com.nexustools.knode.runtime.KNodeProcess.env["HOSTNAME"] = "custom-host"
                com.nexustools.knode.runtime.KNodeProcess.env["USERNAME"] = "custom-user"
                com.nexustools.knode.runtime.KNodeProcess.env["PROCESSOR_IDENTIFIER"] = "CustomCPU"
                withSysProp("user.home", "") {
                    expect(JvmCommonOsSupport.homedir()).toBe("/win/home")
                    com.nexustools.knode.runtime.KNodeProcess.env.remove("USERPROFILE")
                    expect(JvmCommonOsSupport.homedir()).toBe("/")
                }
                withSysProp("java.io.tmpdir", "") {
                    expect(JvmCommonOsSupport.tmpdir()).toBe("/win/temp")
                    com.nexustools.knode.runtime.KNodeProcess.env.remove("TEMP")
                    com.nexustools.knode.runtime.KNodeProcess.env["TMP"] = "/win/tmp2/"
                    expect(JvmCommonOsSupport.tmpdir()).toBe("/win/tmp2")
                    com.nexustools.knode.runtime.KNodeProcess.env.remove("TMP")
                    expect(JvmCommonOsSupport.tmpdir()).toBe("/tmp")
                }
                withSysProp("user.name", "") {
                    expect(KNodeOs.userInfo().username).toBe("custom-user")
                }
                expect(KNodeOs.cpus().first().model).toBe("CustomCPU")
                expect(JvmCommonOsSupport.hostname().isNotBlank()).toBe(true)
            } finally {
                KNodeJvmRuntime.install()
            }

            // On POSIX non-root, raising process priority to -20 triggers EACCES/EPERM when prio > -20
            if (KNodeOs.platform() != "win32") {
                try {
                    val cur = KNodeOs.getPriority(0)
                    if (cur > -20) {
                        var sysErr: KNodeSystemException? = null
                        try {
                            KNodeOs.setPriority(0, -20)
                        } catch (err: KNodeSystemException) {
                            sysErr = err
                        }
                        if (sysErr != null) {
                            expect(sysErr.code == "EACCES" || sysErr.code == "EPERM").toBe(true)
                        }
                    }
                } catch (_: KNodeUnsupportedCapabilityException) {
                    // Expected if FFM is unavailable
                }
            }

            withSysProp("user.home", "") {
                expect(JvmCommonOsSupport.homedir().isNotBlank()).toBe(true)
            }
            withSysProp("java.io.tmpdir", "/custom/tmp/") {
                expect(JvmCommonOsSupport.tmpdir()).toBe("/custom/tmp")
            }
            withSysProp("os.version", "") {
                expect(KNodeOs.version()).toBe(System.getProperty("os.name").orEmpty())
            }
        }
    }
}
