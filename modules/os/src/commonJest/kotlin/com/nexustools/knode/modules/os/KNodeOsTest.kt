package com.nexustools.knode.modules.os

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeOs")
val knodeOsSuite = jestSuite("KNodeOs") {
    describe("KNodeOs") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("reportsRealHostMetricsWhenPlatformSupported") {
            val platform = try {
                KNodeOs.platform()
            } catch (err: KNodeModuleNotEnabledException) {
                expect(err.moduleId).toBe(KNodeModuleId.OS)
                expect {
                    KNodeOs.hostname()
                }.toThrow(KNodeModuleNotEnabledException::class)
                return@it
            }

            expect(platform.isNotBlank()).toBe(true)
            expect(KNodeOs.hostname().isNotBlank()).toBe(true)
            expect(KNodeOs.homedir().isNotBlank()).toBe(true)
            expect(KNodeOs.tmpdir().isNotBlank()).toBe(true)
            expect(KNodeOs.totalmem()).toBeGreaterThan(0L)
            expect(KNodeOs.freemem()).toBeGreaterThanOrEqual(0L)
            expect(KNodeOs.uptime()).toBeGreaterThanOrEqual(0.0)
            expect(KNodeOs.loadavg().size).toBe(3)
            val cpus = KNodeOs.cpus()
            expect(cpus.isNotEmpty()).toBe(true)
            expect(cpus.first().model.isNotBlank()).toBe(true)
            val user = KNodeOs.userInfo()
            expect(user.homedir.isNotBlank()).toBe(true)
            val endian = KNodeOs.endianness()
            expect(endian == KNodeByteOrder.LITTLE_ENDIAN || endian == KNodeByteOrder.BIG_ENDIAN).toBe(true)

            KNodeModuleRegistry.registerProvider(KNodeOsModuleProvider)
            expect(KNode.os).toBe(KNodeOs)
            expect(KNode.isModuleLoaded(KNodeModuleId.OS)).toBe(true)
        }
    }
}
