package com.nexustools.knode.mail.common

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val mailCommonEdgeCasesSuite: JestSuiteNode = jestSuite("MailCommonEdgeCases") {
    describe("MailMd5Digest RFC 1321 and RFC 2202 HMAC-MD5 vectors") {
        it("matches canonical RFC 1321 MD5 test vectors") {
            expect(MailMd5Digest.toHex(MailMd5Digest.md5(ByteArray(0))))
                .toBe("d41d8cd98f00b204e9800998ecf8427e")
            expect(MailMd5Digest.toHex(MailMd5Digest.md5("abc".encodeToByteArray())))
                .toBe("900150983cd24fb0d6963f7d28e17f72")
            expect(MailMd5Digest.toHex(MailMd5Digest.md5("message digest".encodeToByteArray())))
                .toBe("f96b697d7cb7938d525a2f31aaf161d0")
            expect(MailMd5Digest.toHex(MailMd5Digest.md5("abcdefghijklmnopqrstuvwxyz".encodeToByteArray())))
                .toBe("c3fcd3d76192e4007dfb496cca67e13b")
        }

        it("matches RFC 2202 HMAC-MD5 vectors for short and >64-byte keys") {
            val key1 = ByteArray(16) { 0x0b }
            val data1 = "Hi There".encodeToByteArray()
            expect(MailMd5Digest.toHex(MailMd5Digest.hmacMd5(key1, data1)))
                .toBe("9294727a3638bb1c13f48ef8158bfc9d")

            val keyLong = ByteArray(80) { 0xaa.toByte() }
            val dataLong = "Test Using Larger Than Block-Size Key - Hash Key First".encodeToByteArray()
            expect(MailMd5Digest.toHex(MailMd5Digest.hmacMd5(keyLong, dataLong)))
                .toBe("6b1ab7fe4bd7bf8f0b62e6ce61b9d0cd")
        }
    }

    describe("MimeContentType, MimeHeaders, and MailAddress edge cases") {
        it("parses and formats MimeContentType including quoted params and RFC 2231 continuations") {
            val def = MimeContentType.parse(null)
            expect(def.mediaType).toBe("text/plain")
            expect(def.charset).toBe("us-ascii")

            val fallback = MimeContentType.parse("invalid-no-slash")
            expect(fallback.mediaType).toBe("application/octet-stream")

            val complex = MimeContentType.parse(
                "text/plain; charset=\"utf-8\"; note=\"a;b\\\"c\"; filename*0*=utf-8''hello%20; filename*1*=world%21.txt"
            )
            expect(complex.charset).toBe("utf-8")
            expect(complex.parameters["note"]).toBe("a;b\"c")
            expect(complex.parameters["filename"]).toBe("hello world!.txt")
            expect(complex.format()).toContain("note=\"a;b\\\"c\"")

            val singleStar = MimeContentType.parse("application/pdf; filename*=utf-8''doc%201.pdf")
            expect(singleStar.parameters["filename"]).toBe("doc 1.pdf")
        }

        it("parses folded headers with tabs, supports removal/equality, and handles MailAddress lists") {
            val rawHdr = "Subject: Part1\r\n\tPart2\r\nX-Tag: v1\r\n"
            val parsed = MimeHeaders.parse(rawHdr)
            expect(parsed.subject).toBe("Part1 Part2")
            expect(parsed.names()).toEqual(setOf("Subject", "X-Tag"))
            expect(parsed.copy()).toEqual(parsed)
            parsed.remove("X-Tag")
            expect(parsed.contains("x-tag")).toBe(false)

            val list = MailAddress.parseList("\"Doe, John\" <john@example.com>, \"j.smith\"@example.com, <plain@example.com>")
            expect(list).toHaveLength(3)
            expect(list[0].displayName).toBe("Doe, John")
            expect(list[0].address).toBe("john@example.com")
            expect(list[1].localPart).toBe("\"j.smith\"")
            expect(list[2].address).toBe("plain@example.com")

            expect { MailAddress.parse("   ") }.toThrow(MailException::class)
        }
    }

    describe("MimeEncoder RFC 2047/QP/Base64, MimeParser, DotStuffingCodec, and MailAuthMechanism") {
        it("encodes and decodes RFC 2047 B and Q words, long Base64 wrapping, and Quoted-Printable") {
            val longUtf8 = "안녕하세요 ".repeat(12)
            val bWords = MimeEncoder.encodeRfc2047Word(longUtf8, preferBase64 = true)
            expect(bWords).toContain("=?UTF-8?B?")
            expect(MimeEncoder.decodeRfc2047Words(bWords)).toBe(longUtf8)

            val qWord = MimeEncoder.encodeRfc2047Word("Café?_Test", preferBase64 = false)
            expect(qWord).toContain("=?UTF-8?Q?")
            expect(MimeEncoder.decodeRfc2047Words(qWord)).toBe("Café?_Test")

            // Adjacent encoded-words separated by folding whitespace must collapse whitespace
            expect(MimeEncoder.decodeRfc2047Words("=?ISO-8859-1?Q?Hello_?= \r\n =?UTF-8?B?V29ybGQ=?="))
                .toBe("Hello World")

            val rawBinary = ByteArray(120) { it.toByte() }
            val wrappedB64 = MimeEncoder.encodeBase64Mime(rawBinary, lineLength = 76)
            expect(wrappedB64).toContain("\r\n")
            expect(MimeEncoder.decodeBase64Mime(wrappedB64).contentEquals(rawBinary)).toBe(true)

            val qpSrc = "Trailing space \r\nLine with = and UTF-8 café\nLong ${"x".repeat(90)} end\t"
            val qpEnc = MimeEncoder.encodeQuotedPrintable(qpSrc.encodeToByteArray())
            expect(qpEnc).toContain("=\r\n")
            expect(MimeEncoder.decodeQuotedPrintable(qpEnc).decodeToString())
                .toBe("Trailing space \r\nLine with = and UTF-8 café\r\nLong ${"x".repeat(90)} end\t")
        }

        it("parses LF-only raw MIME with ISO-8859-1 charset and attachment Content-Type name") {
            val raw = (
                "From: a@b.com\n" +
                    "Subject: Raw LF\n" +
                    "Content-Type: text/plain; charset=iso-8859-1\n\n"
                ).encodeToByteArray() + byteArrayOf(0x43, 0x61, 0x66, 0xE9.toByte()) // "Café" in ISO-8859-1
            val msg = MimeParser.parse(raw)
            expect(msg.textBody).toBe("Café")
        }

        it("covers DotStuffingCodec unstuff/stuffLines/drainTail and MailAuthMechanism error paths") {
            val stuffed = DotStuffingCodec.stuffLines("a\n.b\nno-newline")
            expect(stuffed).toBe("a\r\n..b\r\nno-newline\r\n.\r\n")
            expect(DotStuffingCodec.unstuff(stuffed.encodeToByteArray()).decodeToString())
                .toBe("a\r\n.b\r\nno-newline\r\n")

            val unstuffer = DotStuffingCodec.Unstuffer()
            expect(unstuffer.feed("partial".encodeToByteArray()).size).toBe(0)
            expect(unstuffer.drainTail().decodeToString()).toBe("partial")

            expect(MailAuthMechanism.fromSaslName("cram-md5")).toBe(MailAuthMechanism.CRAM_MD5)
            expect(MailAuthMechanism.fromSaslName("unknown")).toBeNull()
            expect { MailAuthMechanism.decodePlain("bm8tbnVsbHM=") }.toThrow(MailException::class)
            expect { MailAuthMechanism.decodeXOAuth2("YXV0aD1iYWQ=") }.toThrow(MailException::class)
            expect { MailAuthMechanism.verifyCramMd5Response("bm9zcGFjZQ==", "c", "p") }.toThrow(MailException::class)
        }
    }
}
