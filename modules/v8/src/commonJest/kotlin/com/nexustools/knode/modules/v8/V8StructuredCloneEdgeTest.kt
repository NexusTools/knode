package com.nexustools.knode.modules.v8

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId

@JestSuite("V8StructuredCloneEdge")
val v8StructuredCloneEdgeSuite = jestSuite("V8StructuredCloneEdge") {
    describe("V8StructuredClone all types, cycles, errors, and provider") {
        it("round-trips all supported types including cyclic refs and rejects corrupt headers") {
            expect(KNodeV8ModuleProvider.moduleId).toBe(KNodeModuleId.V8)
            expect(KNodeV8ModuleProvider.create()).toBe(KNodeV8)

            val cycList = mutableListOf<Any>()
            cycList.add(cycList)

            val payload = linkedMapOf<Any?, Any?>(
                "null" to null,
                "unit" to Unit,
                "boolT" to true,
                "boolF" to false,
                "byte" to 7.toByte(),
                "short" to (-12).toShort(),
                "int" to -42,
                "long" to 9_000_000_000L,
                "float" to 1.5f,
                "double" to 3.25,
                "char" to 'Z',
                "str" to "hello 🚀",
                "buf" to KNodeBuffer.from(byteArrayOf(1, 2, 3)),
                "bytes" to byteArrayOf(4, 5),
                "ints" to intArrayOf(6, 7),
                "longs" to longArrayOf(8L, 9L),
                "doubles" to doubleArrayOf(1.25, -2.5),
                "set" to setOf("s1", "s2"),
                "pair" to (1 to "two"),
                "triple" to Triple("a", 2, false),
                "regex" to Regex("[a-z]+"),
                "err" to KNodeException("err-msg", code = "E_CODE"),
                "cyc" to cycList
            )

            val encoded = V8StructuredClone.serialize(payload)
            @Suppress("UNCHECKED_CAST")
            val decoded = V8StructuredClone.deserialize(encoded) as Map<Any?, Any?>
            expect(decoded["null"]).toBeNull()
            expect(decoded["unit"]).toBe(Unit)
            expect(decoded["boolT"]).toBe(true)
            expect(decoded["boolF"]).toBe(false)
            expect((decoded["byte"] as Number).toInt()).toBe(7)
            expect((decoded["short"] as Number).toInt()).toBe(-12)
            expect((decoded["int"] as Number).toInt()).toBe(-42)
            expect(decoded["long"]).toBe(9_000_000_000L)
            expect(decoded["char"]).toBe('Z')
            expect(decoded["str"]).toBe("hello 🚀")
            expect((decoded["buf"] as KNodeBuffer).toByteArray().contentEquals(byteArrayOf(1, 2, 3))).toBe(true)
            expect((decoded["bytes"] as ByteArray).contentEquals(byteArrayOf(4, 5))).toBe(true)
            expect((decoded["ints"] as IntArray).contentEquals(intArrayOf(6, 7))).toBe(true)
            expect((decoded["longs"] as LongArray).contentEquals(longArrayOf(8L, 9L))).toBe(true)
            expect((decoded["doubles"] as DoubleArray).contentEquals(doubleArrayOf(1.25, -2.5))).toBe(true)
            expect(decoded["set"]).toEqual(setOf("s1", "s2"))
            expect(decoded["pair"]).toEqual(1 to "two")
            expect(decoded["triple"]).toEqual(Triple("a", 2, false))
            expect((decoded["regex"] as Regex).pattern).toBe("[a-z]+")
            expect((decoded["err"] as KNodeException).message).toBe("err-msg")
            val decList = decoded["cyc"] as List<*>
            expect(decList[0] === decList).toBe(true)

            expect { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte()))) }
                .toThrow(KNodeException::class)
            expect { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0x01, 15))) }
                .toThrow(KNodeException::class)
            expect { V8StructuredClone.deserialize(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 99))) }
                .toThrow(KNodeException::class)
        }
    }
}
