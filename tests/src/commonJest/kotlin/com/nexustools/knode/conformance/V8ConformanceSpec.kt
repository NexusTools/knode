package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("V8Conformance")
val v8ConformanceSpec = jestSuite("V8Conformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:v8 heap stats, structured serialization, and flags") {
        it("exposes heapStatistics, heapSpaceStatistics, and round-trip serialize/deserialize") {
            val v8 = KNode.v8
            expect(KNode.require(KNodeModuleId.V8.specifier)).toBe(v8)

            if (ConformancePlatformSupport.isBrowserSandbox) {
                expect { v8.getHeapStatistics() }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            val heapStats = v8.getHeapStatistics()
            expect(heapStats.totalHeapSize).toBeGreaterThan(0L)
            expect(heapStats.heapSizeLimit).toBeGreaterThan(0L)

            val spaces = v8.getHeapSpaceStatistics()
            expect(spaces.isNotEmpty()).toBe(true)

            val payload = mapOf(
                "name" to "knode-v8",
                "count" to 42,
                "active" to true,
                "tags" to listOf("a", "b")
            )
            val encoded = v8.serialize(payload)
            expect(encoded.length).toBeGreaterThan(0)
            val decoded = v8.deserialize(encoded)
            expect(decoded).toEqual(payload)

            v8.setFlagsFromString("--max-old-space-size=512")
            if (!ConformancePlatformSupport.isNodeJs) {
                expect { v8.setFlagsFromString("invalid_flag_without_dash") }.toThrow(KNodeException::class)
            }
        }
    }
}
