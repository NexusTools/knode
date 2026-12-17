package com.nexustools.knode.modules.v8

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeV8")
val knodeV8Suite = jestSuite("KNodeV8") {
    afterEach {
        KNodeV8.clearCoverageHook()
        KNodeV8.clearFlagsHook()
        KNodeModuleRegistry.clear()
    }

    describe("KNodeV8") {
        it("structuredCloneHandlesPrimitivesBuffersCollectionsAndCycles") {
            val cyclic = linkedMapOf<String, Any?>("name" to "root")
            val childList = mutableListOf<Any?>(1, 2L, 3.5, true, KNodeBuffer.from("bin"), cyclic)
            cyclic["items"] = childList
            cyclic["self"] = cyclic

            val serialized = KNodeV8.serialize(cyclic)
            val cloned = KNodeV8.deserialize(serialized) as Map<*, *>
            expect(cloned["name"]).toBe("root")
            expect(cloned["self"]).toBe(cloned)
            val clonedList = cloned["items"] as List<*>
            expect(clonedList[0]).toBe(1)
            expect(clonedList[1]).toBe(2L)
            expect(clonedList[2]).toBe(3.5)
            expect(clonedList[3]).toBe(true)
            expect(clonedList[4]).toEqual(KNodeBuffer.from("bin"))
            expect(clonedList[5]).toBe(cloned)

            expect {
                KNodeV8.serialize({ 123 })
            }.toThrow(KNodeException::class)
            expect {
                KNodeV8.deserialize(KNodeBuffer.from(listOf(0x01, 0x02)))
            }.toThrow(KNodeException::class)
        }

        it("heapStatisticsVersionTagAndFlagsWork") {
            val heap = KNodeV8.getHeapStatistics()
            expect(heap.heapSizeLimit >= 0L).toBe(true)
            expect(KNodeV8.getHeapSpaceStatistics().isNotEmpty()).toBe(true)
            expect(KNodeV8.cachedDataVersionTag()).not.toBe(0)

            val receivedFlags = mutableListOf<String>()
            KNodeV8.registerFlagsHook(object : KNodeV8FlagsHook {
                override fun setFlagsFromString(flags: String) {
                    receivedFlags.add(flags)
                }
            })
            KNodeV8.setFlagsFromString("--max-old-space-size=1024 --expose-gc")
            expect(KNodeV8.getFlags()).toContain("--expose-gc")
            expect(receivedFlags).toEqual(listOf("--max-old-space-size=1024 --expose-gc"))
            expect {
                KNodeV8.setFlagsFromString("invalid_flag")
            }.toThrow(KNodeException::class)
            expect {
                KNodeV8.setFlagsFromString("--max-old-space-size=notanumber")
            }.toThrow(KNodeException::class)

            KNodeModuleRegistry.registerProvider(KNodeV8ModuleProvider)
            expect(KNode.v8).toBe(KNodeV8)
            expect(KNode.require(KNodeModuleId.V8.specifier)).toBe(KNodeV8)
        }
    }
}
