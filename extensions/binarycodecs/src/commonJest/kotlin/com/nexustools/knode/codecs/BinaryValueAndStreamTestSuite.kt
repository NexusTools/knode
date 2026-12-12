package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.PassThrough

@JestSuite
val binaryValueAndStreamSuite = jestSuite("BinaryValueAndStreamAdapter") {
    describe("BinaryValue coercions, accessors, and equality") {
        it("coerces across booleans, numbers, strings, dates, UIDs, bytes, arrays, and maps") {
            expect(BinaryValue.Null.isNull).toBe(true)
            expect(BinaryValue.Null.asBoolean(true)).toBe(true)
            expect(BinaryValue.Null.asString("fallback")).toBe("fallback")
            expect(BinaryValue.Null.toPlainValue()).toBeNull()

            val t = BinaryValue.ofBoolean(true)
            expect(t.isBoolean).toBe(true)
            expect(t.asByte()).toBe(1.toByte())
            expect(t.asShort()).toBe(1.toShort())
            expect(t.asInt()).toBe(1)
            expect(t.asLong()).toBe(1L)
            expect(t.asULong()).toBe(1UL)
            expect(t.asFloat()).toBe(1f)
            expect(t.asDouble()).toBe(1.0)
            expect(t.asString()).toBe("true")

            val u64 = BinaryValue.ofUInt64(42UL)
            expect(u64.isInteger).toBe(true)
            expect(u64.isNumber).toBe(true)
            expect(u64.asBoolean()).toBe(true)
            expect(u64.asByte()).toBe(42.toByte())
            expect(u64.asShort()).toBe(42.toShort())
            expect(u64.asInt()).toBe(42)
            expect(u64.asLong()).toBe(42L)
            expect(u64.asFloat()).toBe(42f)
            expect(u64.asDouble()).toBe(42.0)
            expect(u64.asUidOrNull()).toBe(42UL)

            val strNum = BinaryValue.ofString(" 12 ")
            expect(strNum.isString).toBe(true)
            expect(strNum.asByte()).toBe(12.toByte())
            expect(strNum.asShort()).toBe(12.toShort())
            expect(strNum.asInt()).toBe(12)
            expect(strNum.asLong()).toBe(12L)
            expect(strNum.asULong()).toBe(12UL)
            expect(strNum.asFloat()).toBe(12f)
            expect(strNum.asDouble()).toBe(12.0)
            expect(BinaryValue.ofString("yes").asBoolean()).toBe(true)
            expect(BinaryValue.ofString("no").asBoolean(true)).toBe(false)
            expect(BinaryValue.ofString("maybe").asBoolean(true)).toBe(true)

            val date = BinaryValue.ofDate(1_700_000_000_000L)
            expect(date.isDate).toBe(true)
            expect(date.asDateEpochMillisOrNull()).toBe(1_700_000_000_000L)
            expect(date.asLong()).toBe(1_700_000_000_000L)
            expect(date.asDouble()).toBe(1_700_000_000_000.0)

            val uid = BinaryValue.ofUid(77L)
            expect(uid.isUid).toBe(true)
            expect(uid.asUidOrNull()).toBe(77UL)
            expect(uid.asInt()).toBe(77)
            expect(uid.asLong()).toBe(77L)
            expect(uid.asULong()).toBe(77UL)

            val arr = BinaryValue.ofArray(listOf(BinaryValue.ofInt8(10), BinaryValue.ofInt8(20)))
            expect(arr.isArray).toBe(true)
            expect(arr[0]?.asInt()).toBe(10)
            expect(arr[5]).toBeNull()
            expect(arr["missing"]).toBeNull()
            expect(arr.asBytes()).toEqual(byteArrayOf(10, 20))

            val bytes = BinaryValue.ofBytes(byteArrayOf(1, 2, 3))
            expect(bytes.isBytes).toBe(true)
            expect(bytes.toKNodeBuffer().toByteArray()).toEqual(byteArrayOf(1, 2, 3))
            expect(bytes).toEqual(BinaryValue.ofBytes(byteArrayOf(1, 2, 3)))
            expect(bytes == BinaryValue.ofBytes(byteArrayOf(1, 2, 4))).toBe(false)

            val map = BinaryValue.ofMap(linkedMapOf("a" to BinaryValue.ofFloat32(1.5f)))
            expect(map.isMap).toBe(true)
            expect(map["a"]?.isFloatingPoint).toBe(true)
            expect(map[0]).toBeNull()
            expect(map.toAny()).toEqual(linkedMapOf("a" to 1.5f))
            expect(map.toString()).toBe("{\"a\":1.5}")
        }
    }

    describe("BinaryBufferStreamAdapter") {
        it("reads and writes ByteBuffer, ByteArray, and WritableByteBuffer streams") {
            val payload = ByteArray(25) { (it * 3 + 1).toByte() }
            val readableFromBytes = BinaryBufferStreamAdapter.toReadable(
                bytes = payload,
                byteOrder = ByteOrder.BIG_ENDIAN,
                chunkSize = 7
            )
            val readBuf = BinaryBufferStreamAdapter.readAllByteBuffer(readableFromBytes)
            expect(readBuf.toByteArray()).toEqual(payload)

            val readableFromReader = BinaryBufferStreamAdapter.toReadable(
                reader = ReadableByteBuffer(payload, ByteOrder.LITTLE_ENDIAN),
                chunkSize = 6
            )
            val readerOut = BinaryBufferStreamAdapter.readAllReader(readableFromReader)
            expect(readerOut.readAllBytes()).toEqual(payload)

            val directDst = ByteBuffer.allocate(4, ByteOrder.BIG_ENDIAN)
            val directWritable = BinaryBufferStreamAdapter.toWritable(directDst)
            val srcBuf = ByteBuffer.wrap(payload, byteOrder = ByteOrder.BIG_ENDIAN)
            BinaryBufferStreamAdapter.writeByteBuffer(directWritable, srcBuf, endStream = true)
            expect(directDst.toByteArray()).toEqual(payload)

            val pass = PassThrough(KNodeStreamOptions())
            val writer = WritableByteBuffer(byteOrder = ByteOrder.LITTLE_ENDIAN).writeBytes(payload)
            BinaryBufferStreamAdapter.writeFrom(pass, writer, endStream = true)
            val roundTripped = BinaryBufferStreamAdapter.readAllByteBuffer(pass)
            expect(roundTripped.toByteArray()).toEqual(payload)
        }
    }
}
