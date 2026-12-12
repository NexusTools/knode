package com.nexustools.knode.modules.v8

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

private inline fun expectThrowsCode(expectedCode: String, block: () -> Unit) {
    var caught: KNodeException? = null
    try {
        block()
    } catch (err: KNodeException) {
        caught = err
    }
    expect(caught).toBeNotNull()
    expect(caught!!.code).toBe(expectedCode)
}

@JestSuite("V8Extended")
val v8ExtendedSuite = jestSuite("V8Extended") {
    afterEach {
        KNodeV8.clearCoverageHook()
    }

    describe("V8Extended") {
        it("structuredCloneCoversAllPrimitivesArraysCollectionsPairsTriplesRegexExceptionsAndCycles") {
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
            expect(decodedPrimitives.size).toBe(primitives.size)
            for (i in primitives.indices) {
                expect(decodedPrimitives[i]).toEqual(primitives[i])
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
            expect(cloned[1]).toBe(cloned[0])
            expect(cloned[0]).toEqual(sharedBuf)
            expect(cloned[3]).toBe(cloned[2])
            expect(cloned[2] as ByteArray).toEqual(sharedBytes)
            expect(cloned[5]).toBe(cloned[4])
            expect(cloned[4] as IntArray).toEqual(sharedInts)
            expect(cloned[7]).toBe(cloned[6])
            expect(cloned[6] as LongArray).toEqual(sharedLongs)
            expect(cloned[9]).toBe(cloned[8])
            expect(cloned[8] as DoubleArray).toEqual(sharedDoubles)
            expect(cloned[11]).toBe(cloned[10])
            expect(cloned[10]).toEqual(sharedSet)
            expect(cloned[13]).toBe(cloned[12])
            expect(cloned[12]).toEqual(sharedPair)
            expect(cloned[15]).toBe(cloned[14])
            expect(cloned[14]).toEqual(sharedTriple)
            expect(cloned[17]).toBe(cloned[16])
            val clonedRegex = cloned[16] as Regex
            expect(clonedRegex.pattern).toBe(sharedRegex.pattern)
            expect(RegexOption.IGNORE_CASE in clonedRegex.options).toBe(true)
            expect(RegexOption.MULTILINE in clonedRegex.options).toBe(true)
            expect(cloned[19]).toBe(cloned[18])
            val clonedKnErr = cloned[18] as KNodeException
            expect(clonedKnErr.message).toBe("knode failure")
            expect(clonedKnErr.code).toBe("ERR_CUSTOM")
            val clonedPlainErr = cloned[20] as KNodeException
            expect(clonedPlainErr.message).toBe("plain failure")
            expect(clonedPlainErr.code).toBeNull()
        }

        it("structuredCloneRejectsMalformedTruncatedAndUnsupportedInputs") {
            // Unsupported type -> ERR_DATA_CLONE
            expectThrowsCode("ERR_DATA_CLONE") {
                V8StructuredClone.serialize(StringBuilder("not cloneable"))
            }

            // Empty / 1-byte truncated header -> ERR_V8_DESERIALIZATION_FAILED
            expectThrowsCode("ERR_V8_DESERIALIZATION_FAILED") { V8StructuredClone.deserialize(KNodeBuffer.EMPTY) }
            expectThrowsCode("ERR_V8_DESERIALIZATION_FAILED") { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte()))) }

            // Wrong header tag or version
            expectThrowsCode("ERR_V8_DESERIALIZATION_FAILED") { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 99))) }

            // Unknown tag byte
            expectThrowsCode("ERR_V8_DESERIALIZATION_FAILED") { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 15, 0x7F))) }

            // Out-of-bounds object reference ID (TAG_OBJECT_REF = 0x18, id = 5)
            expectThrowsCode("ERR_V8_DESERIALIZATION_FAILED") {
                V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 15, 0x18, 0x05)))
            }

            // Truncated payloads (TAG_INT64 = 0x07, TAG_STRING = 0x0B with length 10, TAG_INT16 = 0x05, TAG_INT32 = 0x08)
            expect { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 15, 0x07, 1, 2))) }.toThrow(KNodeException::class)
            expect { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 15, 0x0B, 10, 65))) }.toThrow(KNodeException::class)
            expect { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 15, 0x05, 1))) }.toThrow(KNodeException::class)
            expect { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 15, 0x08, 1, 2))) }.toThrow(KNodeException::class)

            // Malformed varint (> 64 bits with continuation bit 0x80)
            val badVarint = byteArrayOf(0xFF.toByte(), 15, 0x06) + ByteArray(12) { 0x80.toByte() }
            expectThrowsCode("ERR_V8_DESERIALIZATION_FAILED") { V8StructuredClone.deserialize(KNodeBuffer.from(badVarint)) }
        }

        it("heapStatsAndCoverageHooksBehaveAccurately") {
            val heap = V8PlatformStats.heapStatistics()
            expect(heap.totalHeapSize >= 0L).toBe(true)
            expect(heap.usedHeapSize >= 0L).toBe(true)
            expect(heap.totalPhysicalSize >= 0L).toBe(true)
            expect(heap.totalAvailableSize >= 0L).toBe(true)
            expect(heap.heapSizeLimit >= 0L).toBe(true)

            val spaces = V8PlatformStats.heapSpaceStatistics()
            expect(spaces.isEmpty()).toBe(false)
            for (space in spaces) {
                expect(space.spaceName.isNotEmpty()).toBe(true)
                expect(space.spaceSize >= 0L).toBe(true)
                expect(space.spaceUsedSize >= 0L).toBe(true)
            }

            // Coverage hooks: unregistered throws KNodeUnsupportedCapabilityException
            expect { KNodeV8.takeCoverage() }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { KNodeV8.stopCoverage() }.toThrow(KNodeUnsupportedCapabilityException::class)

            var takeCount = 0
            var stopCount = 0
            KNodeV8.registerCoverageHook(object : KNodeV8CoverageHook {
                override fun takeCoverage() { takeCount++ }
                override fun stopCoverage() { stopCount++ }
            })
            KNodeV8.takeCoverage()
            KNodeV8.stopCoverage()
            expect(takeCount).toBe(1)
            expect(stopCount).toBe(1)

            KNodeV8.clearCoverageHook()
            expect { KNodeV8.takeCoverage() }.toThrow(KNodeUnsupportedCapabilityException::class)
        }
    }
}
