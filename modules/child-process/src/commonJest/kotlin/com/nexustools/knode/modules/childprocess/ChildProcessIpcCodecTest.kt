package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

private inline fun captureIpcCode(block: () -> Unit): String? =
    try {
        block()
        null
    } catch (err: KNodeException) {
        err.code
    }

@JestSuite("ChildProcessIpcCodec")
val childProcessIpcCodecSuite = jestSuite("ChildProcessIpcCodec") {
    describe("ChildProcessIpcCodec") {
        it("encodesAndDecodesAllJsonTypesEscapesAndErrors") {
            val payload = mapOf(
                "nil" to null,
                "boolT" to true,
                "boolF" to false,
                "int" to -42,
                "long" to 9_000_000_000L,
                "short" to 7.toShort(),
                "byte" to 3.toByte(),
                "float" to 1.5f,
                "double" to 2.25e2,
                "str" to "a\"b\\c\b\u000C\n\r\t\u0007",
                "list" to listOf<Any?>(1, "two", listOf(true)),
                "arr" to arrayOf<Any?>("x", 9),
                "nested" to mapOf<Any?, Any?>(null to "null-key", "emptyArr" to emptyList<Any?>(), "emptyMap" to emptyMap<String, Any?>())
            )
            val encoded = ChildProcessIpcCodec.encodeLine(payload).decodeToString()
            expect(encoded.endsWith("\n")).toBe(true)
            val decoded = ChildProcessIpcCodec.decodeLine(encoded) as Map<*, *>
            expect(decoded["nil"]).toBeNull()
            expect(decoded["boolT"]).toBe(true)
            expect(decoded["boolF"]).toBe(false)
            expect(decoded["int"]).toBe(-42)
            expect(decoded["long"]).toBe(9_000_000_000L)
            expect(decoded["str"]).toBe("a\"b\\c\b\u000C\n\r\t\u0007")

            // Decode unicode & slash escapes + numbers with exponent
            expect(ChildProcessIpcCodec.decodeLine("\"\\/\\u0041\"")).toBe("/A")
            expect(ChildProcessIpcCodec.decodeLine("  3.5e1  ")).toBe(35.0)
            expect(ChildProcessIpcCodec.decodeLine("[]")).toEqual(emptyList<Any?>())
            expect(ChildProcessIpcCodec.decodeLine("{}")).toEqual(emptyMap<String, Any?>())

            // Encoding error branches
            expect(captureIpcCode { ChildProcessIpcCodec.encodeLine(Float.NaN) }).toBe("ERR_INVALID_ARG_TYPE")
            expect(captureIpcCode { ChildProcessIpcCodec.encodeLine(Double.POSITIVE_INFINITY) }).toBe("ERR_INVALID_ARG_TYPE")
            expect(captureIpcCode { ChildProcessIpcCodec.encodeLine(object {}) }).toBe("ERR_INVALID_ARG_TYPE")

            // Decoding error branches
            expect(captureIpcCode { ChildProcessIpcCodec.decodeLine("   ") }).toBe("ERR_IPC_PROTOCOL")
            expect(captureIpcCode { ChildProcessIpcCodec.decodeLine("true extra") }).toBe("ERR_IPC_PROTOCOL")
            expect(captureIpcCode { ChildProcessIpcCodec.decodeLine("nulx") }).toBe("ERR_IPC_PROTOCOL")
            expect(captureIpcCode { ChildProcessIpcCodec.decodeLine("@") }).toBe("ERR_IPC_PROTOCOL")
            expect(captureIpcCode { ChildProcessIpcCodec.decodeLine("\"\\") }).toBe("ERR_IPC_PROTOCOL")
            expect(captureIpcCode { ChildProcessIpcCodec.decodeLine("\"\\x\"") }).toBe("ERR_IPC_PROTOCOL")
            expect(captureIpcCode { ChildProcessIpcCodec.decodeLine("\"\\u12\"") }).toBe("ERR_IPC_PROTOCOL")
            expect(captureIpcCode { ChildProcessIpcCodec.decodeLine("\"\\uZZZZ\"") }).toBe("ERR_IPC_PROTOCOL")
            expect(captureIpcCode { ChildProcessIpcCodec.decodeLine("\"unterminated") }).toBe("ERR_IPC_PROTOCOL")
            expect(captureIpcCode { ChildProcessIpcCodec.decodeLine("[1") }).toBe("ERR_IPC_PROTOCOL")
            expect(captureIpcCode { ChildProcessIpcCodec.decodeLine("[1 2]") }).toBe("ERR_IPC_PROTOCOL")
            expect(captureIpcCode { ChildProcessIpcCodec.decodeLine("{1:2}") }).toBe("ERR_IPC_PROTOCOL")
            expect(captureIpcCode { ChildProcessIpcCodec.decodeLine("{\"a\" 1}") }).toBe("ERR_IPC_PROTOCOL")
            expect(captureIpcCode { ChildProcessIpcCodec.decodeLine("{\"a\":1") }).toBe("ERR_IPC_PROTOCOL")
            expect(captureIpcCode { ChildProcessIpcCodec.decodeLine("{\"a\":1;}") }).toBe("ERR_IPC_PROTOCOL")
            expect(captureIpcCode { ChildProcessIpcCodec.decodeLine("-") }).toBe("ERR_IPC_PROTOCOL")
        }
    }
}
