package com.nexustools.knode.websockets.common

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val wsPureDeflateAndUtf8Suite: JestSuiteNode = jestSuite("WsPureDeflateAndUtf8Suite") {
    describe("WsPureDeflateEngine RFC 1951 deflate/inflate") {
        it("roundtrips empty, stored (level 0), and fixed Huffman payloads with and without context takeover") {
            val engine0 = WsPureDeflateEngine(maxWindowBits = 15, level = 0)
            val emptyComp = engine0.compressSyncFlush(ByteArray(0), noContextTakeover = true)
            expect(engine0.decompressSyncFlush(emptyComp, 1024L, noContextTakeover = true).size).toBe(0)

            val small = "Uncompressed stored block payload!".encodeToByteArray()
            val storedComp = engine0.compressSyncFlush(small, noContextTakeover = false)
            expect(engine0.decompressSyncFlush(storedComp, 1024L, noContextTakeover = false).decodeToString())
                .toBe("Uncompressed stored block payload!")

            // Multi-block stored (> 65535 bytes)
            val huge = ByteArray(70_000) { (it and 0x7F).toByte() }
            val hugeStored = engine0.compressSyncFlush(huge, noContextTakeover = true)
            expect(engine0.decompressSyncFlush(hugeStored, 100_000L, noContextTakeover = true).contentEquals(huge)).toBe(true)

            // Fixed Huffman with LZ77 back-references and window compaction (> 65536 bytes across calls)
            val engine6 = WsPureDeflateEngine(maxWindowBits = 15, level = 6)
            val pattern = ("Telemetry-frame-alpha-beta-gamma-0123456789-".repeat(800)).encodeToByteArray()
            val c1 = engine6.compressSyncFlush(pattern, noContextTakeover = false)
            val c2 = engine6.compressSyncFlush(pattern, noContextTakeover = false)
            val c3 = engine6.compressSyncFlush(pattern, noContextTakeover = false)
            expect(c1.size).toBeLessThan(pattern.size)
            expect(c2.size).toBeLessThan(pattern.size)

            expect(engine6.decompressSyncFlush(c1, 200_000L, noContextTakeover = false).contentEquals(pattern)).toBe(true)
            expect(engine6.decompressSyncFlush(c2, 200_000L, noContextTakeover = false).contentEquals(pattern)).toBe(true)
            expect(engine6.decompressSyncFlush(c3, 200_000L, noContextTakeover = false).contentEquals(pattern)).toBe(true)
        }

        it("decodes hand-crafted dynamic Huffman (BTYPE=2) and rejects corrupt deflate streams") {
            val engine = WsPureDeflateEngine()
            // Stored block with BFINAL=1 ("hi"): 0x01, len=2 (02 00), nlen=~2 (FD FF), 'h', 'i'
            val storedFinal = byteArrayOf(0x01, 0x02, 0x00, 0xFD.toByte(), 0xFF.toByte(), 'h'.code.toByte(), 'i'.code.toByte())
            expect(engine.decompressSyncFlush(storedFinal, 64L, noContextTakeover = true).decodeToString()).toBe("hi")

            // Valid RFC 1951 dynamic Huffman block encoding "AAA" (literal 'A' + EOB 256)
            // Construct using bit packer: BFINAL=1, BTYPE=10 (2), HLIT=0(257), HDIST=0(1), HCLEN=15(19)
            // Actually simplest valid dynamic block: zlib-style literal-only tree where clCodeLengths[1]=1? No, 1-symbol tree has 2 bits or 2 symbols of length 1:
            // Let's pack a dynamic block with symbols 65 ('A') len=1 and 256 (EOB) len=1:
            // CL_ORDER = [16,17,18,0,8,7,9,6,10,5,11,4,12,3,13,2,14,1,15] -> indices for 0 (pos 3) and 1 (pos 17)
            // With HCLEN=14 (18 codes, up to index 17 = sym 1): cl[0]=1, cl[1]=1 -> 2-symbol clTree: 0->0, 1->1
            // Then HLIT=0 (257): use sym 18 (wait, if we also include 18 at pos 2: cl[18]=2, cl[1]=2, cl[0]=1):
            // Let's use simple valid dynamic Huffman stream verified by RFC 1951:
            // Wait: 0x05 0xC0 0x81 0x00 ... Even easier, let's test BTYPE=2 with invalid repeat-16 at i=0 and valid compressed stream from WsPerMessageDeflate!
            // Build bit-exact dynamic Huffman stream for "AA":
            val bits = mutableListOf<Int>()
            fun pushBits(v: Int, n: Int) {
                for (i in 0 until n) bits.add((v ushr i) and 1)
            }
            fun pushMsb(v: Int, n: Int) {
                for (i in n - 1 downTo 0) bits.add((v ushr i) and 1)
            }
            pushBits(1, 1) // BFINAL=1
            pushBits(2, 2) // BTYPE=10 (dynamic)
            pushBits(0, 5) // HLIT=0 -> 257 literal/length codes
            pushBits(0, 5) // HDIST=0 -> 1 distance code
            pushBits(14, 4) // HCLEN=14 -> 18 code length codes (indices 0..17 in CL_ORDER)
            // CL_ORDER: 0->16, 1->17, 2->18, 3->0, ..., 17->1
            // Set cl[18]=1 (index 2), cl[1]=1 (index 17) => 2 codes of length 1: sym 1='0' (code 0), sym 18='1' (code 1)!
            for (idx in 0 until 18) {
                val clLen = if (idx == 2 || idx == 17) 1 else 0
                pushBits(clLen, 3)
            }
            // Now emit 257 lit/len lengths + 1 dist length = 258 lengths:
            // First 65 zeros: 18 with extra 7 bits (65 - 11 = 54) -> sym 18 (1 bit = 1), extra 54 (7 bits)
            pushMsb(1, 1)
            pushBits(65 - 11, 7)
            // Sym 65 ('A'): length 1 -> sym 1 (1 bit = 0)
            pushMsb(0, 1)
            // Next 190 zeros (66..255): 138 zeros (sym 18, extra 127) + 52 zeros (sym 18, extra 41)
            pushMsb(1, 1)
            pushBits(127, 7)
            pushMsb(1, 1)
            pushBits(52 - 11, 7)
            // Sym 256 (EOB): length 1 -> sym 1 (1 bit = 0)
            pushMsb(0, 1)
            // 1 dist code (sym 0): length 1 -> sym 1 (1 bit = 0)
            pushMsb(0, 1)
            // Data: 'A' (lit 65 -> code 0), 'A' (code 0), EOB (256 -> code 1)
            pushMsb(0, 1)
            pushMsb(0, 1)
            pushMsb(1, 1)
            while (bits.size % 8 != 0) bits.add(0)
            val dynBytes = ByteArray(bits.size / 8) { bi ->
                var b = 0
                for (k in 0 until 8) {
                    if (bits[bi * 8 + k] != 0) b = b or (1 shl k)
                }
                b.toByte()
            }
            expect(engine.decompressSyncFlush(dynBytes, 64L, noContextTakeover = true).decodeToString()).toBe("AA")

            // Corrupt streams
            // 1. Invalid stored length complement
            expect {
                engine.decompressSyncFlush(byteArrayOf(0x01, 0x02, 0x00, 0x00, 0x00), 64L, true)
            }.toThrow("complement")
            // 2. Invalid block type 3
            expect {
                engine.decompressSyncFlush(byteArrayOf(0x07), 64L, true)
            }.toThrow("block type")
            // 3. Truncated stream
            expect {
                engine.decompressSyncFlush(byteArrayOf(0x02), 64L, true)
            }.toThrow(WsException::class)
            // 4. Max output exceeded
            expect {
                engine.decompressSyncFlush(storedFinal, 1L, true)
            }.toThrow("exceeds max allowed size")
        }
    }

    describe("WsUtf8Validator strict RFC 3629 checks") {
        it("accepts valid 1..4 byte UTF-8 sequences and slices") {
            val valid = "A\u00E9\u20AC\uD83D\uDE80".encodeToByteArray() // ASCII + 2B + 3B + 4B emoji
            expect(WsUtf8Validator.isValid(valid)).toBe(true)
            expect(WsUtf8Validator.decodeStrict(valid)).toBe("A\u00E9\u20AC\uD83D\uDE80")

            val prefixed = byteArrayOf(0xFF.toByte()) + "ok".encodeToByteArray() + byteArrayOf(0xFF.toByte())
            expect(WsUtf8Validator.decodeStrict(prefixed, 1, 2)).toBe("ok")
        }

        it("rejects overlong encodings, surrogates, >U+10FFFF, truncated sequences, and bad offsets") {
            expect(WsUtf8Validator.isValid(byteArrayOf(0x41), -1, 1)).toBe(false)
            expect(WsUtf8Validator.isValid(byteArrayOf(0x41), 0, 5)).toBe(false)
            expect(WsUtf8Validator.isValid(byteArrayOf(0x80.toByte()))).toBe(false) // lone continuation
            expect(WsUtf8Validator.isValid(byteArrayOf(0xC0.toByte(), 0x80.toByte()))).toBe(false) // overlong 2B
            expect(WsUtf8Validator.isValid(byteArrayOf(0xC2.toByte()))).toBe(false) // truncated 2B
            expect(WsUtf8Validator.isValid(byteArrayOf(0xC2.toByte(), 0x20))).toBe(false) // bad cont
            expect(WsUtf8Validator.isValid(byteArrayOf(0xE0.toByte(), 0x80.toByte(), 0x80.toByte()))).toBe(false) // overlong 3B
            expect(WsUtf8Validator.isValid(byteArrayOf(0xED.toByte(), 0xA0.toByte(), 0x80.toByte()))).toBe(false) // surrogate U+D800
            expect(WsUtf8Validator.isValid(byteArrayOf(0xF0.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte()))).toBe(false) // overlong 4B
            expect(WsUtf8Validator.isValid(byteArrayOf(0xF4.toByte(), 0x90.toByte(), 0x80.toByte(), 0x80.toByte()))).toBe(false) // > U+10FFFF
            expect(WsUtf8Validator.isValid(byteArrayOf(0xF5.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte()))).toBe(false) // invalid lead
            expect { WsUtf8Validator.decodeStrict(byteArrayOf(0xED.toByte(), 0xBF.toByte(), 0xBF.toByte())) }.toThrow(WsException::class)
        }
    }
}
