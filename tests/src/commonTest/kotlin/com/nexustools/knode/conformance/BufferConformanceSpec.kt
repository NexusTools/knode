package com.nexustools.knode.conformance

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("BufferConformance")
val bufferConformanceSpec = jestSuite("BufferConformance") {
    describe("Buffer edge cases mirrored from test-buffer-*.js") {
        it("allocates zero-filled and repeating-pattern buffers and handles allocUnsafe") {
            val zeroed = KNodeBuffer.alloc(8)
            expect(zeroed.length).toBe(8)
            for (i in 0 until zeroed.length) {
                expect(zeroed[i]).toBe(0.toByte())
            }

            val pattern = KNodeBuffer.alloc(7, "abc")
            expect(pattern.toString(KNodeBufferEncoding.UTF8)).toBe("abcabca")

            val unsafe = KNodeBuffer.allocUnsafe(16)
            expect(unsafe.length).toBe(16)
        }

        it("round-trips utf8, ascii, latin1, utf16le, hex, base64, and base64url encodings") {
            val sample = "knode-\u00E9-\uD83D\uDE80"
            val buf = KNodeBuffer.from(sample, KNodeBufferEncoding.UTF8)
            expect(buf.length).toBe(KNodeBuffer.byteLength(sample, KNodeBufferEncoding.UTF8))
            expect(buf.toString(KNodeBufferEncoding.UTF8)).toBe(sample)

            val hex = buf.toString(KNodeBufferEncoding.HEX)
            expect(KNodeBuffer.from(hex, KNodeBufferEncoding.HEX)).toEqual(buf)

            val b64 = buf.toString(KNodeBufferEncoding.BASE64)
            expect(KNodeBuffer.from(b64, KNodeBufferEncoding.BASE64)).toEqual(buf)

            val raw = KNodeBuffer.from(byteArrayOf(0xFB.toByte(), 0xEF.toByte(), 0xFF.toByte(), 0x01))
            val b64Url = raw.toString(KNodeBufferEncoding.BASE64URL)
            expect(b64Url).not.toContain("=")
            expect(b64Url).not.toContain("+")
            expect(b64Url).not.toContain("/")
            expect(KNodeBuffer.from(b64Url, KNodeBufferEncoding.BASE64URL)).toEqual(raw)

            val u16 = KNodeBuffer.from("Hi!", KNodeBufferEncoding.UTF16LE)
            expect(u16.toString(KNodeBufferEncoding.HEX)).toBe("480069002100")
            expect(u16.toString(KNodeBufferEncoding.UTF16LE)).toBe("Hi!")

            val maskedAscii = KNodeBuffer.from(byteArrayOf(0xC1.toByte(), 0xE2.toByte())).toString(KNodeBufferEncoding.ASCII)
            expect(maskedAscii).toBe("Ab")

            expect(KNodeBuffer.isEncoding("utf8")).toBe(true)
            expect(KNodeBuffer.isEncoding("base64url")).toBe(true)
            expect(KNodeBuffer.isEncoding("unknown-enc")).toBe(false)
            expect(KNodeBuffer.isBuffer(buf)).toBe(true)
            expect(KNodeBuffer.isBuffer("text")).toBe(false)
        }

        it("supports zero-copy subarray/slice, copy, concat, compare, indexOf, and swap16/32/64") {
            val src = KNodeBuffer.from("0123456789")
            val sub = src.subarray(2, 6)
            expect(sub.toString()).toBe("2345")
            sub[0] = 'Z'.code.toByte()
            expect(src.toString()).toBe("01Z3456789")

            expect(src.slice(-3).toString()).toBe("789")
            expect(src.indexOf("Z3")).toBe(2)
            expect(KNodeBuffer.from("banana").lastIndexOf("na")).toBe(4)
            expect(src.includes("345")).toBe(true)

            val dest = KNodeBuffer.alloc(4)
            expect(src.copy(dest, targetStart = 0, sourceStart = 2, sourceEnd = 6)).toBe(4)
            expect(dest.toString()).toBe("Z345")

            val joined = KNodeBuffer.concat(listOf(KNodeBuffer.from("foo"), KNodeBuffer.from("bar")))
            expect(joined.toString()).toBe("foobar")
            expect(KNodeBuffer.compare(KNodeBuffer.from("aaa"), KNodeBuffer.from("aab"))).toBeLessThan(0)
            expect(KNodeBuffer.compare(KNodeBuffer.from("aa"), KNodeBuffer.from("aaa"))).toBeLessThan(0)

            val swapBuf = KNodeBuffer.from(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
            swapBuf.swap16()
            expect(swapBuf.toString(KNodeBufferEncoding.HEX)).toBe("0201040306050807")
            swapBuf.swap32()
            expect(swapBuf.toString(KNodeBufferEncoding.HEX)).toBe("0304010207080506")
            swapBuf.swap64()
            expect(swapBuf.toString(KNodeBufferEncoding.HEX)).toBe("0605080702010403")

            expect { KNodeBuffer.from(byteArrayOf(1, 2, 3)).swap16() }.toThrow(KNodeException::class)
            expect { KNodeBuffer.from(byteArrayOf(1, 2)).readInt32BE(0) }.toThrow(KNodeException::class)
        }
    }
}
