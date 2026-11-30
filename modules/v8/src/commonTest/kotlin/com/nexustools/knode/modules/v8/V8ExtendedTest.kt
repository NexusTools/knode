package com.nexustools.knode.modules.v8

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class V8ExtendedTest {
    @AfterTest
    fun tearDown() {
        KNodeV8.clearCoverageHook()
    }

    @Test
    fun structuredCloneCoversAllPrimitivesArraysCollectionsPairsTriplesRegexExceptionsAndCycles() {
        // Every primitive & special boundary value
        val primitives = listOf<Any?>(
            null,
            Unit,
            false,
            true,
            Byte.MIN_VALUE,
            Byte.MAX_VALUE,
            Short.MIN_VALUE,
            Short.MAX_VALUE,
            0,
            -1,
            Int.MIN_VALUE,
            Int.MAX_VALUE,
            Long.MIN_VALUE,
            Long.MAX_VALUE,
            -3.25f,
            1e-9,
            'Ω',
            "",
            "Hello 世界 🚀"
        )
        val decodedPrimitives = V8StructuredClone.deserialize(V8StructuredClone.serialize(primitives)) as List<*>
        assertEquals(primitives.size, decodedPrimitives.size)
        for (i in primitives.indices) {
            assertEquals(primitives[i], decodedPrimitives[i], "Primitive mismatch at index $i")
        }

        // Typed arrays, KNodeBuffer, Set, Pair, Triple, Regex, Exceptions, and shared object references
        val sharedBuf = KNodeBuffer.from("shared-buf")
        val sharedBytes = byteArrayOf(1, 2, -1, 127)
        val sharedInts = intArrayOf(Int.MIN_VALUE, 0, 42, Int.MAX_VALUE)
        val sharedLongs = longArrayOf(Long.MIN_VALUE, 999999999999L, Long.MAX_VALUE)
        val sharedDoubles = doubleArrayOf(-0.5, 0.0, 3.1415926535)
        val sharedSet = linkedSetOf<Any?>("a", 1, "b")
        val sharedPair = "left" to 42
        val sharedTriple = Triple(1, "mid", true)
        val sharedRegex = Regex("^hello\\s+world$", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
        val sharedKNodeErr = KNodeException("knode failure", code = "ERR_CUSTOM")
        val plainErr = IllegalStateException("plain failure")

        val graph = listOf(
            sharedBuf, sharedBuf,
            sharedBytes, sharedBytes,
            sharedInts, sharedInts,
            sharedLongs, sharedLongs,
            sharedDoubles, sharedDoubles,
            sharedSet, sharedSet,
            sharedPair, sharedPair,
            sharedTriple, sharedTriple,
            sharedRegex, sharedRegex,
            sharedKNodeErr, sharedKNodeErr,
            plainErr
        )
        val cloned = V8StructuredClone.deserialize(V8StructuredClone.serialize(graph)) as List<*>
        assertSame(cloned[0], cloned[1])
        assertEquals(sharedBuf, cloned[0])
        assertSame(cloned[2], cloned[3])
        assertContentEquals(sharedBytes, cloned[2] as ByteArray)
        assertSame(cloned[4], cloned[5])
        assertContentEquals(sharedInts, cloned[4] as IntArray)
        assertSame(cloned[6], cloned[7])
        assertContentEquals(sharedLongs, cloned[6] as LongArray)
        assertSame(cloned[8], cloned[9])
        assertContentEquals(sharedDoubles, cloned[8] as DoubleArray)
        assertSame(cloned[10], cloned[11])
        assertEquals(sharedSet, cloned[10])
        assertSame(cloned[12], cloned[13])
        assertEquals(sharedPair, cloned[12])
        assertSame(cloned[14], cloned[15])
        assertEquals(sharedTriple, cloned[14])
        assertSame(cloned[16], cloned[17])
        val clonedRegex = cloned[16] as Regex
        assertEquals(sharedRegex.pattern, clonedRegex.pattern)
        assertTrue(RegexOption.IGNORE_CASE in clonedRegex.options)
        assertTrue(RegexOption.MULTILINE in clonedRegex.options)
        assertSame(cloned[18], cloned[19])
        val clonedKnErr = cloned[18] as KNodeException
        assertEquals("knode failure", clonedKnErr.message)
        assertEquals("ERR_CUSTOM", clonedKnErr.code)
        val clonedPlainErr = cloned[20] as KNodeException
        assertEquals("plain failure", clonedPlainErr.message)
        assertNull(clonedPlainErr.code)
    }

    @Test
    fun structuredCloneRejectsMalformedTruncatedAndUnsupportedInputs() {
        // Unsupported type -> ERR_DATA_CLONE
        val cloneErr = assertFailsWith<KNodeException> {
            V8StructuredClone.serialize(StringBuilder("not cloneable"))
        }
        assertEquals("ERR_DATA_CLONE", cloneErr.code)

        // Empty / 1-byte truncated header -> ERR_V8_DESERIALIZATION_FAILED
        assertEquals(
            "ERR_V8_DESERIALIZATION_FAILED",
            assertFailsWith<KNodeException> { V8StructuredClone.deserialize(KNodeBuffer.EMPTY) }.code
        )
        assertEquals(
            "ERR_V8_DESERIALIZATION_FAILED",
            assertFailsWith<KNodeException> { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte()))) }.code
        )

        // Wrong header tag or version
        assertEquals(
            "ERR_V8_DESERIALIZATION_FAILED",
            assertFailsWith<KNodeException> { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 99))) }.code
        )

        // Unknown tag byte
        assertEquals(
            "ERR_V8_DESERIALIZATION_FAILED",
            assertFailsWith<KNodeException> { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 15, 0x7F))) }.code
        )

        // Out-of-bounds object reference ID (TAG_OBJECT_REF = 0x18, id = 5)
        assertEquals(
            "ERR_V8_DESERIALIZATION_FAILED",
            assertFailsWith<KNodeException> {
                V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 15, 0x18, 0x05)))
            }.code
        )

        // Truncated payloads (TAG_INT64 = 0x07, TAG_STRING = 0x0B with length 10, TAG_INT16 = 0x05, TAG_INT32 = 0x08)
        assertFailsWith<KNodeException> { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 15, 0x07, 1, 2))) }
        assertFailsWith<KNodeException> { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 15, 0x0B, 10, 65))) }
        assertFailsWith<KNodeException> { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 15, 0x05, 1))) }
        assertFailsWith<KNodeException> { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 15, 0x08, 1, 2))) }

        // Malformed varint (> 64 bits with continuation bit 0x80)
        val badVarint = byteArrayOf(0xFF.toByte(), 15, 0x06) + ByteArray(12) { 0x80.toByte() }
        assertEquals(
            "ERR_V8_DESERIALIZATION_FAILED",
            assertFailsWith<KNodeException> { V8StructuredClone.deserialize(KNodeBuffer.from(badVarint)) }.code
        )
    }

    @Test
    fun heapStatsAndCoverageHooksBehaveAccurately() {
        val heap = V8PlatformStats.heapStatistics()
        assertTrue(heap.totalHeapSize >= 0L)
        assertTrue(heap.usedHeapSize >= 0L)
        assertTrue(heap.totalPhysicalSize >= 0L)
        assertTrue(heap.totalAvailableSize >= 0L)
        assertTrue(heap.heapSizeLimit >= 0L)

        val spaces = V8PlatformStats.heapSpaceStatistics()
        assertFalse(spaces.isEmpty())
        for (space in spaces) {
            assertTrue(space.spaceName.isNotEmpty())
            assertTrue(space.spaceSize >= 0L)
            assertTrue(space.spaceUsedSize >= 0L)
        }

        // Coverage hooks: unregistered throws KNodeUnsupportedCapabilityException
        assertFailsWith<KNodeUnsupportedCapabilityException> { KNodeV8.takeCoverage() }
        assertFailsWith<KNodeUnsupportedCapabilityException> { KNodeV8.stopCoverage() }

        var takeCount = 0
        var stopCount = 0
        KNodeV8.registerCoverageHook(object : KNodeV8CoverageHook {
            override fun takeCoverage() { takeCount++ }
            override fun stopCoverage() { stopCount++ }
        })
        KNodeV8.takeCoverage()
        KNodeV8.stopCoverage()
        assertEquals(1, takeCount)
        assertEquals(1, stopCount)

        KNodeV8.clearCoverageHook()
        assertFailsWith<KNodeUnsupportedCapabilityException> { KNodeV8.takeCoverage() }
    }
}
