package com.nexustools.knode.codecs

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("BinaryNumberClassifier")
val binaryNumberClassifierSuite = jestSuite("BinaryNumberClassifier") {
    describe("classifyNumberToBinaryValue and BinaryObjectCodec numeric preservation") {
        it("preserves integer widths, non-integers, negative zero, infinities, NaN, and large doubles") {
            expect(BinaryValue.ofNumber(Byte.MIN_VALUE).asInt()).toBe(Byte.MIN_VALUE.toInt())
            expect(BinaryValue.ofNumber(Byte.MAX_VALUE).asInt()).toBe(Byte.MAX_VALUE.toInt())
            expect(BinaryValue.ofNumber(300.toShort()).asInt()).toBe(300)
            expect(BinaryValue.ofNumber(Short.MIN_VALUE).asInt()).toBe(Short.MIN_VALUE.toInt())
            expect(BinaryValue.ofNumber(70_000).asInt()).toBe(70_000)
            expect(BinaryValue.ofNumber(Int.MIN_VALUE).asInt()).toBe(Int.MIN_VALUE)
            expect(BinaryValue.ofNumber(Int.MAX_VALUE).asInt()).toBe(Int.MAX_VALUE)
            expect(BinaryValue.ofNumber(9_000_000_000L).asLong()).toBe(9_000_000_000L)

            val f32 = BinaryValue.ofNumber(1.5f)
            expect(f32.isFloatingPoint).toBe(true)
            expect(f32.asFloat()).toBe(1.5f)

            val f64 = BinaryValue.ofNumber(1.123456789)
            expect(f64.isFloatingPoint).toBe(true)
            expect(f64.asDouble()).toBe(1.123456789)

            val wholeDouble = BinaryValue.ofFloat64(1.0)
            expect(wholeDouble.asString()).toBe("1.0")

            val negZero = BinaryValue.ofNumber(-0.0)
            expect(negZero.isFloatingPoint).toBe(true)
            expect((1.0 / negZero.asDouble()) < 0.0).toBe(true)
            expect(negZero.asString()).toBe("-0.0")

            val nanVal = BinaryValue.ofNumber(Double.NaN)
            expect(nanVal.isFloatingPoint).toBe(true)
            expect(nanVal.asDouble().isNaN()).toBe(true)

            val posInf = BinaryValue.ofNumber(Double.POSITIVE_INFINITY)
            expect(posInf.isFloatingPoint).toBe(true)
            expect(posInf.asDouble()).toBe(Double.POSITIVE_INFINITY)

            val negInf = BinaryValue.ofNumber(Double.NEGATIVE_INFINITY)
            expect(negInf.isFloatingPoint).toBe(true)
            expect(negInf.asDouble()).toBe(Double.NEGATIVE_INFINITY)

            val bigDouble = BinaryValue.ofNumber(5_000_000_000.0)
            expect(bigDouble.isFloatingPoint).toBe(true)
            expect(bigDouble.asDouble()).toBe(5_000_000_000.0)
        }

        it("round-trips unboxed numbers through BinaryObjectCodec and BinaryJson without truncation") {
            expect(BinaryObjectCodec.toValue(70_000).asInt()).toBe(70_000)
            expect(BinaryObjectCodec.toValue(300.toShort()).asInt()).toBe(300)
            expect(BinaryObjectCodec.toValue(1.123456789).asDouble()).toBe(1.123456789)
            expect(BinaryObjectCodec.toValue(5_000_000_000.0).asDouble()).toBe(5_000_000_000.0)

            val payload = linkedMapOf<String, Any?>(
                "i8" to (-42).toByte(),
                "i16" to 1234.toShort(),
                "i32" to 70_000,
                "i64" to 9_000_000_000L,
                "f32" to 1.5f,
                "f64" to 1.123456789,
                "bigDouble" to 5_000_000_000.0
            )
            val encoded = BinaryJson.encode(payload)
            val decoded = BinaryJson.decodeValueOrNull(encoded)
            expect(decoded).toBeNotNull()
            expect(decoded!!["i8"]?.asInt()).toBe(-42)
            expect(decoded["i16"]?.asInt()).toBe(1234)
            expect(decoded["i32"]?.asInt()).toBe(70_000)
            expect(decoded["i64"]?.asLong()).toBe(9_000_000_000L)
            expect(decoded["f32"]?.asFloat()).toBe(1.5f)
            expect(decoded["f64"]?.asDouble()).toBe(1.123456789)
            expect(decoded["bigDouble"]?.asDouble()).toBe(5_000_000_000.0)
        }
    }
}
