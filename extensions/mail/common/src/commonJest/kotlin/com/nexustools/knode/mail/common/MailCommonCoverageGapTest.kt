package com.nexustools.knode.mail.common

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("MailCommonCoverageGap")
val mailCommonCoverageGapSuite: JestSuiteNode = jestSuite("MailCommonCoverageGapTest") {

    it("covers MailMessage.Builder fields, encode(), equals/hashCode, MailAddress, MailAttachment, and MimePart equality") {
        val inlineImg = MailAttachment("logo.png", "image/png", byteArrayOf(1, 2, 3, 4), contentId = "cid-logo", disposition = "inline")
        val binAtt = MailAttachment("report.bin", "application/octet-stream", byteArrayOf(5, 6, 7))
        val binAttCopy = MailAttachment("report.bin", "application/octet-stream", byteArrayOf(5, 6, 7))
        expect(binAtt == binAttCopy).toBe(true)
        expect(binAtt.hashCode()).toBe(binAttCopy.hashCode())
        expect(binAtt == inlineImg).toBe(false)

        val msg1 = MailMessage.Builder()
            .from(MailAddress("sender@example.com", "Alice Sender"))
            .to("to1@example.com", "to2@example.com")
            .cc("cc@example.com")
            .bcc("bcc@example.com")
            .replyTo("reply@example.com")
            .subject("Coverage Test")
            .messageId("<id-1@example.com>")
            .date("Mon, 14 Dec 2026 00:00:00 +0000")
            .inReplyTo("<parent@example.com>")
            .references("<root@example.com>", "<parent@example.com>")
            .text("Plain body")
            .html("<p>HTML body <img src='cid:cid-logo'/></p>")
            .attach(inlineImg)
            .attach(binAtt)
            .attach("extra.txt", "hello".encodeToByteArray(), "text/plain")
            .inline("badge.png", "cid-badge", byteArrayOf(9, 8), "image/png")
            .header("X-Priority", "1")
            .build()

        expect(msg1.allRecipients().size).toBe(4)
        val encoded = msg1.encode()
        val parsed = MimeParser.parse(encoded)
        expect(parsed.headers.get("Subject")).toBe("Coverage Test")
        expect(parsed.headers.get("In-Reply-To")).toBe("<parent@example.com>")

        val msgSame = MailMessage.Builder()
            .from("sender@example.com", "Alice Sender")
            .to(MailAddress.parse("to1@example.com"), MailAddress.parse("to2@example.com"))
            .cc(MailAddress.parse("cc@example.com"))
            .bcc(MailAddress.parse("bcc@example.com"))
            .replyTo(MailAddress.parse("reply@example.com"))
            .subject("Coverage Test")
            .messageId("<id-1@example.com>")
            .date("Mon, 14 Dec 2026 00:00:00 +0000")
            .inReplyTo("<parent@example.com>")
            .references("<root@example.com>", "<parent@example.com>")
            .text("Plain body")
            .html("<p>HTML body <img src='cid:cid-logo'/></p>")
            .attach(inlineImg)
            .attach(binAtt)
            .attach("extra.txt", "hello".encodeToByteArray(), "text/plain")
            .inline("badge.png", "cid-badge", byteArrayOf(9, 8), "image/png")
            .header("X-Priority", "1")
            .build()
        expect(msg1 == msgSame).toBe(true)
        expect(msg1.hashCode()).toBe(msgSame.hashCode())
        expect(msg1 == msg1.copy(subject = "Other")).toBe(false)

        // MimePart equality, hashCode, and isMultipart
        val partA = MimePart(bodyBytes = byteArrayOf(10, 20), bodyText = "ab", filename = "a.txt", disposition = "attachment", contentId = "c1")
        val partB = MimePart(bodyBytes = byteArrayOf(10, 20), bodyText = "ab", filename = "a.txt", disposition = "attachment", contentId = "c1")
        val partMulti = MimePart(contentType = MimeContentType("multipart", "mixed", mapOf("boundary" to "b1")), parts = listOf(partA))
        expect(partA == partB).toBe(true)
        expect(partA.hashCode()).toBe(partB.hashCode())
        expect(partA.isMultipart).toBe(false)
        expect(partMulti.isMultipart).toBe(true)
        expect(partA == partMulti).toBe(false)

        // MailAddress parsing & formatting edge cases
        val quoted = MailAddress.parse("\"Doe, Jane\" <jane@example.com>")
        expect(quoted.address).toBe("jane@example.com")
        expect(quoted.format()).toContain("jane@example.com")
        val bare = MailAddress.parse("bare@example.com")
        expect(bare.displayName).toBeNull()
        expect(bare.format()).toBe("bare@example.com")
    }
}
