package com.nexustools.knode.modules.zlib

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeZlibOptions
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

private fun buildGzipWithHeaderFlags(
    payloadText: String,
    fextra: ByteArray? = null,
    fname: String? = null,
    fcomment: String? = null,
    includeFhcrc: Boolean = false
): ByteArray {
    val base = KNodeZlib.gzipSync(KNodeBuffer.from(payloadText)).toByteArray()
    // base[0..9] is fixed 10-byte header; base[10 .. base.size-8] is raw deflate; last 8 bytes are trailer
    var flg = 0
    if (fextra != null) flg = flg or 0x04
    if (fname != null) flg = flg or 0x08
    if (fcomment != null) flg = flg or 0x10
    if (includeFhcrc) flg = flg or 0x02

    val hdr = ByteArrayOutputStream()
    hdr.write(0x1F)
    hdr.write(0x8B)
    hdr.write(0x08)
    hdr.write(flg)
    hdr.write(base, 4, 6)
    if (fextra != null) {
        hdr.write(fextra.size and 0xFF)
        hdr.write((fextra.size ushr 8) and 0xFF)
        hdr.write(fextra)
    }
    if (fname != null) {
        hdr.write(fname.encodeToByteArray())
        hdr.write(0)
    }
    if (fcomment != null) {
        hdr.write(fcomment.encodeToByteArray())
        hdr.write(0)
    }
    if (includeFhcrc) {
        val crc = CRC32().apply { update(hdr.toByteArray()) }.value.toInt()
        hdr.write(crc and 0xFF)
        hdr.write((crc ushr 8) and 0xFF)
    }
    val out = ByteArrayOutputStream()
    out.write(hdr.toByteArray())
    out.write(base, 10, base.size - 10)
    return out.toByteArray()
}

private inline fun captureZlibSysCode(block: () -> Unit): String? =
    try {
        block()
        null
    } catch (err: KNodeSystemException) {
        err.code
    }

@JestSuite("JvmZlibEdge")
val jvmZlibEdgeSuite = jestSuite("JvmZlibEdge") {
    describe("JvmZlibEdge") {
        it("parsesAllGzipHeaderFlagsConcatenatedMembersAndDetectsCorruption") {
            val allFlagsGz = buildGzipWithHeaderFlags(
                payloadText = "gzip-with-all-rfc1952-headers",
                fextra = byteArrayOf(0x41, 0x42, 0x43),
                fname = "hello.txt",
                fcomment = "header-comment",
                includeFhcrc = true
            )
            // Feed 1 byte at a time via streaming session to cover every partial-header state boundary
            val session = PlatformZlib.createStreamSession(ZlibStreamKind.GUNZIP, KNodeZlibOptions())
            val out = ByteArrayOutputStream()
            try {
                for (i in allFlagsGz.indices) {
                    val piece = session.processChunk(byteArrayOf(allFlagsGz[i]), finish = i == allFlagsGz.lastIndex)
                    out.write(piece)
                }
            } finally {
                session.close()
            }
            expect(out.toByteArray().decodeToString()).toBe("gzip-with-all-rfc1952-headers")

            // Zero-length FEXTRA + FCOMMENT-only + FHCRC-only + concatenated multi-member gzip stream
            val member1 = buildGzipWithHeaderFlags("partA|", fextra = ByteArray(0))
            val member2 = buildGzipWithHeaderFlags("partB|", fcomment = "c")
            val member3 = buildGzipWithHeaderFlags("partC", includeFhcrc = true)
            expect(KNodeZlib.gunzipSync(KNodeBuffer.wrap(member1 + member2 + member3)).toString())
                .toBe("partA|partB|partC")

            // Unknown reserved header flag bits (0xE0)
            val badFlagGz = member1.copyOf().apply { this[3] = (this[3].toInt() or 0x20).toByte() }
            expect(captureZlibSysCode { KNodeZlib.gunzipSync(KNodeBuffer.wrap(badFlagGz)) }).toBe("Z_DATA_ERROR")

            // Corrupt payload bytes
            val badPayloadGz = KNodeZlib.gzipSync(KNodeBuffer.from("payload")).toByteArray().apply {
                this[11] = (this[11].toInt() xor 0xFF).toByte()
            }
            expect(captureZlibSysCode { KNodeZlib.gunzipSync(KNodeBuffer.wrap(badPayloadGz)) }).toBe("Z_DATA_ERROR")

            // Wrong CRC32 in trailer
            val badCrcGz = KNodeZlib.gzipSync(KNodeBuffer.from("crc-check")).toByteArray().apply {
                this[this.size - 8] = (this[this.size - 8].toInt() xor 0x01).toByte()
            }
            expect(captureZlibSysCode { KNodeZlib.gunzipSync(KNodeBuffer.wrap(badCrcGz)) }).toBe("Z_DATA_ERROR")

            // Wrong ISIZE in trailer
            val badLenGz = KNodeZlib.gzipSync(KNodeBuffer.from("len-check")).toByteArray().apply {
                this[this.size - 1] = (this[this.size - 1].toInt() xor 0x01).toByte()
            }
            expect(captureZlibSysCode { KNodeZlib.gunzipSync(KNodeBuffer.wrap(badLenGz)) }).toBe("Z_DATA_ERROR")

            // Truncated gzip stream
            val truncatedGz = member1.copyOf(member1.size - 3)
            expect(captureZlibSysCode { KNodeZlib.gunzipSync(KNodeBuffer.wrap(truncatedGz)) }).toBe("Z_DATA_ERROR")

            // Truncated raw deflate stream -> unexpected EOF
            val rawDeflate = KNodeZlib.deflateRawSync(
                KNodeBuffer.from("raw-deflate-truncated"),
                KNodeZlibOptions(level = 5)
            ).toByteArray()
            expect(captureZlibSysCode {
                KNodeZlib.inflateRawSync(KNodeBuffer.wrap(rawDeflate.copyOf(maxOf(1, rawDeflate.size / 2))))
            }).toBe("Z_DATA_ERROR")

            // Large data chunk splitting with small chunkSize (exercises multi-pass chunkBuf loops & close idempotency)
            val bigPayload = "zlib-multichunk-stream-".repeat(400)
            val smallChunkOpts = KNodeZlibOptions(chunkSize = 1024, level = 6)
            val bigDf = KNodeZlib.deflateSync(KNodeBuffer.from(bigPayload), smallChunkOpts)
            expect(KNodeZlib.inflateSync(bigDf, smallChunkOpts).toString()).toBe(bigPayload)

            val sess = PlatformZlib.createStreamSession(ZlibStreamKind.DEFLATE, smallChunkOpts)
            val c1 = sess.processChunk(bigPayload.encodeToByteArray(), finish = false)
            val c2 = sess.processChunk(ByteArray(0), finish = true)
            sess.close()
            expect(sess.processChunk(byteArrayOf(1), finish = true).isEmpty()).toBe(true)
            sess.close()
            expect(KNodeZlib.inflateSync(KNodeBuffer.wrap(c1 + c2)).toString()).toBe(bigPayload)
        }
    }
}
