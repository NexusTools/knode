package com.nexustools.knode.modules.v8

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeV8Test {
    @AfterTest
    fun tearDown() {
        KNodeV8.clearCoverageHook()
        KNodeModuleRegistry.clear()
    }

    @Test
    fun structuredCloneHandlesPrimitivesBuffersCollectionsAndCycles() {
        val cyclic = linkedMapOf<String, Any?>("name" to "root")
        val childList = mutableListOf<Any?>(1, 2L, 3.5, true, KNodeBuffer.from("bin"), cyclic)
        cyclic["items"] = childList
        cyclic["self"] = cyclic

        val serialized = KNodeV8.serialize(cyclic)
        val cloned = KNodeV8.deserialize(serialized) as Map<*, *>
        assertEquals("root", cloned["name"])
        assertSame(cloned, cloned["self"])
        val clonedList = cloned["items"] as List<*>
        assertEquals(1, clonedList[0])
        assertEquals(2L, clonedList[1])
        assertEquals(3.5, clonedList[2])
        assertEquals(true, clonedList[3])
        assertEquals(KNodeBuffer.from("bin"), clonedList[4])
        assertSame(cloned, clonedList[5])

        assertFailsWith<KNodeException> {
            KNodeV8.serialize({ 123 })
        }
        assertFailsWith<KNodeException> {
            KNodeV8.deserialize(KNodeBuffer.from(listOf(0x01, 0x02)))
        }
    }

    @Test
    fun heapStatisticsVersionTagAndFlagsWork() {
        val heap = KNodeV8.getHeapStatistics()
        assertTrue(heap.heapSizeLimit >= 0L)
        assertTrue(KNodeV8.getHeapSpaceStatistics().isNotEmpty())
        assertNotEquals(0, KNodeV8.cachedDataVersionTag())

        KNodeV8.setFlagsFromString("--max-old-space-size=1024 --expose-gc")
        assertTrue(KNodeV8.getFlags().contains("--expose-gc"))
        assertFailsWith<KNodeException> {
            KNodeV8.setFlagsFromString("invalid_flag")
        }

        KNodeModuleRegistry.registerProvider(KNodeV8ModuleProvider)
        assertSame(KNodeV8, KNode.v8)
        assertSame(KNodeV8, KNode.require(KNodeModuleId.V8.specifier))
    }
}
