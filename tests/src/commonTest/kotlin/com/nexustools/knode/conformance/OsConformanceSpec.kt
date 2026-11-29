package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("OsConformance")
val osConformanceSpec = jestSuite("OsConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:os edge cases mirrored from test-os-*.js") {
        it("reports host platform, arch, EOL, devNull, memory, CPUs, loadavg, and userInfo") {
            val os = KNode.os
            expect(KNode.require(KNodeModuleId.OS.specifier)).toBe(os)

            expect(os.platform().isNotBlank()).toBe(true)
            expect(os.arch().isNotBlank()).toBe(true)
            expect(os.type().isNotBlank()).toBe(true)
            expect(os.release().isNotBlank()).toBe(true)
            expect(os.hostname().isNotBlank()).toBe(true)
            expect(os.homedir().isNotBlank()).toBe(true)
            expect(os.tmpdir().isNotBlank()).toBe(true)
            expect(os.eol == "\n" || os.eol == "\r\n").toBe(true)
            expect(os.devNull.isNotBlank()).toBe(true)
            expect(os.uptime()).toBeGreaterThanOrEqual(0.0)
            expect(os.loadavg()).toHaveLength(3)

            val endian = os.endianness()
            expect(endian == KNodeByteOrder.LITTLE_ENDIAN || endian == KNodeByteOrder.BIG_ENDIAN).toBe(true)

            val cpus = os.cpus()
            expect(cpus.isNotEmpty()).toBe(true)
            expect(cpus.first().model.isNotBlank()).toBe(true)

            if (ConformancePlatformSupport.isBrowserSandbox) {
                expect { os.userInfo() }.toThrow(KNodeUnsupportedCapabilityException::class)
            } else {
                expect(os.totalmem()).toBeGreaterThan(0L)
                expect(os.freemem()).toBeGreaterThanOrEqual(0L)
                expect(os.userInfo().username.isNotBlank()).toBe(true)
            }
        }
    }
}
