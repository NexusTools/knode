package com.nexustools.knode.mail.common

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val mimeCodecAndParserSuite: JestSuiteNode = jestSuite("MimeCodecAndParser") {
    describe("MailAddress and MimeHeaders") {
        it("parses and formats ASCII and UTF-8 display names and addresses") {
            val alice = MailAddress.parse("\"Alice, Dev\" <alice@example.com>")
            expect(alice.address).toBe("alice@example.com")
            expect(alice.displayName).toBe("Alice, Dev")
            expect(alice.localPart).toBe("alice")
            expect(alice.domain).toBe("example.com")

            val utf8 = MailAddress("kim@example.com", "김민수")
            val wire = utf8.format(encodeNonAscii = true)
            expect(wire).toContain("=?UTF-8?")
            val reparsed = MailAddress.parse(wire)
            expect(reparsed.address).toBe("kim@example.com")
            expect(reparsed.displayName).toBe("김민수")
        }

        it("supports case-insensitive multi-value headers and header folding/unfolding") {
            val headers = MimeHeaders()
                .set("Subject", "Long test subject line that needs folding across multiple lines without losing content")
                .add("Received", "from smtp1.example.com")
                .add("Received", "from smtp2.example.com")

            expect(headers.get("subject")).toContain("folding")
            expect(headers.getAll("RECEIVED")).toEqual(
                listOf("from smtp1.example.com", "from smtp2.example.com")
            )

            val serialized = headers.serialize()
            val parsed = MimeHeaders.parse(serialized)
            expect(parsed.getAll("received")).toEqual(headers.getAll("received"))
            expect(parsed.subject).toBe(headers.subject)
        }
    }

    describe("MimeEncoder and MimeParser multipart roundtrip") {
        it("encodes and parses nested alternative + related + mixed with attachments and inline CIDs") {
            val attachmentBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x00, 0x01, 0xFF.toByte(), 0x42)
            val inlineLogoBytes = "SVG_INLINE_DATA".encodeToByteArray()

            val msg = MailMessage.Builder()
                .from("sender@example.com", "Sender Bot")
                .to("alice@example.com", "bob@example.com")
                .cc("carol@example.com")
                .subject("Quarterly Report — 2026 🚀")
                .text("Plain body line 1\r\n.Dot line start\r\nLine 3 with UTF-8 café")
                .html("<html><body><h1>Report</h1><img src=\"cid:logo@knode\"/></body></html>")
                .inline("logo.svg", "<logo@knode>", inlineLogoBytes, "image/svg+xml")
                .attach("image.png", attachmentBytes, "image/png")
                .header("X-Custom-Trace", "knode-test-42")
                .build()

            val encoded = MimeEncoder.encode(msg)
            val decoded = MimeParser.parse(encoded)

            expect(decoded.from?.address).toBe("sender@example.com")
            expect(decoded.to.map { it.address }).toEqual(listOf("alice@example.com", "bob@example.com"))
            expect(decoded.cc.map { it.address }).toEqual(listOf("carol@example.com"))
            expect(decoded.subject).toBe("Quarterly Report — 2026 🚀")
            expect(decoded.textBody).toContain(".Dot line start")
            expect(decoded.textBody).toContain("café")
            expect(decoded.htmlBody).toContain("cid:logo@knode")
            expect(decoded.headers.get("x-custom-trace")).toBe("knode-test-42")

            expect(decoded.inlineResources).toHaveLength(1)
            expect(decoded.inlineResources[0].content.contentEquals(inlineLogoBytes)).toBeTruthy()
            expect(decoded.attachments).toHaveLength(1)
            expect(decoded.attachments[0].filename).toBe("image.png")
            expect(decoded.attachments[0].content.contentEquals(attachmentBytes)).toBeTruthy()

            // Live RFC 5322 UTC Date formatting and non-hardcoded Date header
            expect(MimeEncoder.formatRfc5322UtcDate(0L)).toBe("Thu, 01 Jan 1970 00:00:00 +0000")
            expect(MimeEncoder.formatRfc5322UtcDate(1_709_164_800_000L)).toBe("Thu, 29 Feb 2024 00:00:00 +0000")
            expect(decoded.headers.date).toBeNotNull()
            expect(decoded.headers.date).not.toBe("Thu, 01 Jan 2026 00:00:00 +0000")
            expect(MimeEncoder.generateBoundary()).not.toBe(MimeEncoder.generateBoundary())
        }
    }

    describe("DotStuffingCodec and MailAuthMechanism vectors") {
        it("stuffs and unstuffs lines starting with dots even across split streaming chunks") {
            val raw = "First line\r\n.Leading dot\r\n..Double dot\r\nLast line\r\n".encodeToByteArray()
            val stuffed = DotStuffingCodec.stuff(raw)
            val stuffedText = stuffed.decodeToString()
            expect(stuffedText).toContain("\r\n..Leading dot\r\n")
            expect(stuffedText).toContain("\r\n...Double dot\r\n")
            expect(stuffedText.endsWith("\r\n.\r\n")).toBeTruthy()

            val unstuffer = DotStuffingCodec.Unstuffer()
            val out = mutableListOf<Byte>()
            var pos = 0
            while (pos < stuffed.size && !unstuffer.isFinished) {
                val step = minOf(5, stuffed.size - pos)
                out.addAll(unstuffer.feed(stuffed, pos, step).toList())
                pos += step
            }
            expect(unstuffer.isFinished).toBeTruthy()
            expect(out.toByteArray().decodeToString()).toBe(raw.decodeToString())
        }

        it("verifies SASL PLAIN, XOAUTH2, CRAM-MD5, and APOP cryptographic vectors") {
            val plain = MailAuthMechanism.encodePlain("alice", "s3cr3t", "admin")
            val (authz, authc, pass) = MailAuthMechanism.decodePlain(plain)
            expect(authz).toBe("admin")
            expect(authc).toBe("alice")
            expect(pass).toBe("s3cr3t")

            val oauth = MailAuthMechanism.encodeXOAuth2("alice@example.com", "ya29.token")
            val (oUser, oTok) = MailAuthMechanism.decodeXOAuth2(oauth)
            expect(oUser).toBe("alice@example.com")
            expect(oTok).toBe("ya29.token")

            val challenge = "<1896.697170952@dbc.mtview.ca.us>"
            val cramResp = MailAuthMechanism.encodeCramMd5Response("tim", "tanstaaftanstaaf", challenge)
            val (cUser, valid) = MailAuthMechanism.verifyCramMd5Response(cramResp, challenge, "tanstaaftanstaaf")
            expect(cUser).toBe("tim")
            expect(valid).toBeTruthy()

            val apop = MailAuthMechanism.computeApopDigest(challenge, "tanstaaf")
            expect(apop).toBe("c4c9334bac560ecc979e58001b3e22fb")
        }
    }
}
