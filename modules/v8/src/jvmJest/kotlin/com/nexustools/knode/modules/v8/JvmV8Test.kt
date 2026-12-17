package com.nexustools.knode.modules.v8

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import java.lang.management.ManagementFactory
import java.lang.management.MemoryType

@JestSuite("JvmV8")
val jvmV8Suite = jestSuite("JvmV8") {
    describe("JvmV8") {
        it("heapSpaceStatisticsReflectsRealManagementFactoryMemoryPools") {
            val expectedHeapPoolNames = ManagementFactory.getMemoryPoolMXBeans()
                .filter { it.type == MemoryType.HEAP }
                .map { it.name }
            val spaces = KNodeV8.getHeapSpaceStatistics()
            expect(spaces.map { it.spaceName }).toEqual(expectedHeapPoolNames)
            val heap = KNodeV8.getHeapStatistics()
            expect(heap.heapSizeLimit >= heap.totalHeapSize).toBe(true)
            expect(heap.usedHeapSize >= 0L).toBe(true)
        }
    }
}
