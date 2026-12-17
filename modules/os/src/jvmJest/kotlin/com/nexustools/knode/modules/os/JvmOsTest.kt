package com.nexustools.knode.modules.os

import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jvm.KNodeJvmRuntime

private inline fun withSystemProperty(key: String, value: String?, block: () -> Unit) {
    val prev = System.getProperty(key)
    try {
        if (value == null) System.clearProperty(key) else System.setProperty(key, value)
        block()
    } finally {
        if (prev == null) System.clearProperty(key) else System.setProperty(key, prev)
    }
}

private inline fun <reified T : KNodeException> expectThrowsCode(expectedCode: String, block: () -> Unit) {
    var caught: T? = null
    try {
        block()
    } catch (err: Throwable) {
        if (err is T) {
            caught = err
        } else {
            throw err
        }
    }
    expect(caught).toBeNotNull()
    expect(caught!!.code).toBe(expectedCode)
}

@JestSuite("JvmOs")
val jvmOsSuite = jestSuite("JvmOs") {
    describe("JvmOs") {
        it("jvmEnumeratesNetworkInterfacesAndPriority") {
            KNodeJvmRuntime.install()
            val ifaces = KNodeOs.networkInterfaces()
            expect(ifaces.isNotEmpty()).toBe(true)
            val firstEntries = ifaces.values.flatten()
            expect(firstEntries.isNotEmpty()).toBe(true)
            expect(firstEntries.any { it.mac.contains(':') && it.cidr?.contains('/') == true }).toBe(true)

            try {
                val prio = KNodeOs.getPriority(0)
                expect(prio in -20..19).toBe(true)
                val selfPid = ProcessHandle.current().pid().toInt()
                expect(KNodeOs.getPriority(selfPid)).toBe(prio)
                KNodeOs.setPriority(0, prio)
            } catch (_: KNodeUnsupportedCapabilityException) {
                // Expected on JDK < 22 without FFM native bridge or /proc
            }

            expectThrowsCode<KNodeSystemException>("ESRCH") { KNodeOs.getPriority(-5) }
            expectThrowsCode<KNodeSystemException>("ESRCH") { KNodeOs.getPriority(999_999_999) }

            expectThrowsCode<KNodeException>("ERR_OUT_OF_RANGE") { KNodeOs.setPriority(0, -21) }
            expectThrowsCode<KNodeException>("ERR_OUT_OF_RANGE") { KNodeOs.setPriority(0, 20) }
            expectThrowsCode<KNodeSystemException>("ESRCH") { KNodeOs.setPriority(-1, 0) }
            expectThrowsCode<KNodeSystemException>("ESRCH") { KNodeOs.setPriority(999_999_999, 0) }
            expect(OsClkTckSupport.clkTckHz() > 0L).toBe(true)

            expect(KNodeOs.cpus().isNotEmpty()).toBe(true)
            if (KNodeOs.platform() == "win32") {
                expect(KNodeOs.eol).toBe("\r\n")
                expect(KNodeOs.devNull).toBe("\\\\.\\nul")
            } else {
                expect(KNodeOs.eol).toBe("\n")
                expect(KNodeOs.devNull).toBe("/dev/null")
            }
        }

        it("jvmCommonOsSupportCoversArchMachineFallbacksAndProcHelpers") {
            KNodeJvmRuntime.install()
            expect(JvmCommonOsSupport.hostname().isNotBlank()).toBe(true)
            expect(
                JvmCommonOsSupport.endianness() == KNodeByteOrder.LITTLE_ENDIAN ||
                    JvmCommonOsSupport.endianness() == KNodeByteOrder.BIG_ENDIAN
            ).toBe(true)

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
                    expect(JvmCommonOsSupport.normalizedArch()).toBe(expected.first)
                    expect(JvmCommonOsSupport.normalizedMachine()).toBe(expected.second)
                }
            }

            // Empty user.home / java.io.tmpdir trigger env fallbacks cleanly
            expect(JvmCommonOsSupport.homedir().isNotBlank()).toBe(true)
            withSystemProperty("user.home", "") {
                expect(JvmCommonOsSupport.homedir().isNotBlank()).toBe(true)
            }
            expect(JvmCommonOsSupport.tmpdir().isNotBlank()).toBe(true)
            withSystemProperty("java.io.tmpdir", "") {
                expect(JvmCommonOsSupport.tmpdir().isNotBlank()).toBe(true)
            }
            withSystemProperty("java.io.tmpdir", "/") {
                expect(JvmCommonOsSupport.tmpdir()).toBe("/")
            }

            // Invoke /proc parsers (returns real metrics on Linux, null on Windows/macOS)
            JvmCommonOsSupport.readProcMemInfo()
            JvmCommonOsSupport.readProcUptime()
            JvmCommonOsSupport.readProcLoadAvg()
            JvmCommonOsSupport.readProcCpus()
            JvmCommonOsSupport.readSelfUidGid()
        }

        it("jvmOsModuleCoversPlatformVariantsAndMetrics") {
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
                    expect(KNodeOs.platform()).toBe(expectedPlatform)
                    expect(KNodeOs.type()).toBe(expectedType)
                    if (expectedPlatform == "win32") {
                        expect(KNodeOs.eol).toBe("\r\n")
                        expect(KNodeOs.devNull).toBe("\\\\.\\nul")
                    } else {
                        expect(KNodeOs.eol).toBe("\n")
                        expect(KNodeOs.devNull).toBe("/dev/null")
                    }
                    expect(KNodeOs.freemem() >= 0L).toBe(true)
                    expect(KNodeOs.totalmem() > 0L).toBe(true)
                    expect(KNodeOs.uptime() >= 0.0).toBe(true)
                    expect(KNodeOs.loadavg().size).toBe(3)
                    expect(KNodeOs.cpus().isNotEmpty()).toBe(true)
                    val user = KNodeOs.userInfo()
                    expect(user.homedir).toBeNotNull()
                    expect(KNodeOs.arch().isNotBlank()).toBe(true)
                    expect(KNodeOs.machine().isNotBlank()).toBe(true)
                    expect(KNodeOs.hostname().isNotBlank()).toBe(true)
                    expect(KNodeOs.homedir().isNotBlank()).toBe(true)
                    expect(KNodeOs.tmpdir().isNotBlank()).toBe(true)
                }
            }

            withSystemProperty("os.version", "") {
                expect(KNodeOs.release()).toBe("")
                expect(KNodeOs.version()).toBe(System.getProperty("os.name").orEmpty())
            }
            withSystemProperty("os.version", "1.2.3") {
                expect(KNodeOs.release()).toBe("1.2.3")
                expect(KNodeOs.version().endsWith(" 1.2.3")).toBe(true)
            }
            withSystemProperty("user.name", "") {
                expect(KNodeOs.userInfo().username).toBeNotNull()
            }
        }
    }
}
