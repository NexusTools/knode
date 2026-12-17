package com.nexustools.knode.mail.pop3

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.mail.common.MailException
import com.nexustools.knode.mail.common.MailMessage

@JestSuite
val pop3UnitSuite: JestSuiteNode = jestSuite("Pop3UnitSuite") {
    describe("Pop3Response parsing, APOP timestamp extraction, and formatting") {
        it("parses +OK and -ERR status lines and rejects malformed lines") {
            val ok = Pop3Response.parseStatusLine("+OK server ready <123.456@mail.local>\r\n")
            expect(ok.isOk).toBe(true)
            expect(ok.statusText).toBe("server ready <123.456@mail.local>")
            expect(ok.extractApopTimestamp()).toBe("<123.456@mail.local>")
            expect(ok.formatStatusLine()).toBe("+OK server ready <123.456@mail.local>\r\n")

            val bareOk = Pop3Response.parseStatusLine("+OK")
            expect(bareOk.isOk).toBe(true)
            expect(bareOk.statusText).toBe("")
            expect(bareOk.formatStatusLine()).toBe("+OK\r\n")
            expect(bareOk.extractApopTimestamp()).toBeNull()

            val err = Pop3Response.parseStatusLine("-ERR permission denied\n")
            expect(err.isOk).toBe(false)
            expect(err.statusText).toBe("permission denied")
            expect(err.formatStatusLine()).toBe("-ERR permission denied\r\n")

            val bareErr = Pop3Response.parseStatusLine("-ERR")
            expect(bareErr.isOk).toBe(false)
            expect(bareErr.formatStatusLine()).toBe("-ERR\r\n")

            expect(Pop3Response.ok("hi <no_at>").extractApopTimestamp()).toBeNull()
            expect(Pop3Response.ok("hi <bad space@host>").extractApopTimestamp()).toBeNull()
            expect { Pop3Response.parseStatusLine("INVALID") }.toThrow(MailException::class)

            val r1 = Pop3Response.ok("s", listOf("l1"), byteArrayOf(1, 2))
            val r2 = Pop3Response.ok("s", listOf("l1"), byteArrayOf(1, 2))
            expect(r1).toEqual(r2)
            expect(r1.hashCode()).toBe(r2.hashCode())
            expect(r1.toString()).toContain("bodyBytes=2")
        }
    }

    describe("InMemoryPop3MailboxStore operations") {
        it("stores messages, preserves order/UIDs, and commits selective deletions") {
            val store = InMemoryPop3MailboxStore()
            val uid1 = store.addMessage("alice", MailMessage.Builder().from("a@b").to("alice@b").subject("One").text("1").build())
            val uid2 = store.addMessage("alice", "Subject: Two\r\n\r\n2\r\n".encodeToByteArray())
            expect(store.listMessages("alice").map { it.uid }).toEqual(listOf(uid1, uid2))

            store.commitDeletions("alice", setOf(uid1))
            expect(store.listMessages("alice").map { it.uid }).toEqual(listOf(uid2))
        }
    }
}
