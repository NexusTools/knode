package com.nexustools.knode.mail.imap

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val imapUnitSuite: JestSuiteNode = jestSuite("ImapUnitSuite") {
    describe("ImapTokenizer WireReader, S-expression parser, and sequence sets") {
        it("reads synchronizing {n} and non-synchronizing {n+} literals across split TCP chunks") {
            val syncCallbacks = mutableListOf<Int>()
            val reader = ImapTokenizer.WireReader { sz -> syncCallbacks.add(sz) }

            val wire = (
                "A1 APPEND \"INBOX\" {5}\r\nHELLO\r\n" +
                    "A2 APPEND \"Sent\" {0+}\r\n\r\n" +
                    "A3 FETCH 1 (ENVELOPE (\"Mon\" \"Subj \\\"Q\\\"\" NIL) BODY[HEADER] {4}\r\nHDR\n)\r\n"
                ).encodeToByteArray()

            val frames = mutableListOf<ImapTokenizer.WireFrame>()
            for (b in wire) {
                frames.addAll(reader.feed(byteArrayOf(b)))
            }
            expect(frames).toHaveLength(3)
            expect(syncCallbacks).toEqual(listOf(5, 4))

            val t1 = ImapTokenizer.parseTokens(frames[0])
            expect(ImapTokenizer.tokenAsString(t1[0])).toBe("A1")
            expect(ImapTokenizer.tokenAsString(t1[1])).toBe("APPEND")
            expect(ImapTokenizer.tokenAsString(t1[2])).toBe("INBOX")
            expect((t1[3] as ImapTokenizer.LiteralToken).asString()).toBe("HELLO")

            val t2 = ImapTokenizer.parseTokens(frames[1])
            expect((t2[3] as ImapTokenizer.LiteralToken).bytes.size).toBe(0)

            val t3 = ImapTokenizer.parseTokens(frames[2])
            expect(ImapTokenizer.tokenAsString(t3[0])).toBe("A3")
            val fetchList = t3[3] as ImapTokenizer.ListToken
            expect(ImapTokenizer.tokenAsString(fetchList.items[0])).toBe("ENVELOPE")
            val envList = fetchList.items[1] as ImapTokenizer.ListToken
            expect(ImapTokenizer.tokenAsString(envList.items[1])).toBe("Subj \"Q\"")
            expect(envList.items[2]).toBe(ImapTokenizer.NilToken)
            expect(ImapTokenizer.tokenAsString(fetchList.items[2])).toBe("BODY[HEADER]")
            expect((fetchList.items[3] as ImapTokenizer.LiteralToken).asString()).toBe("HDR\n")

            reader.feed("PARTIAL".encodeToByteArray())
            expect(reader.drainLeftoverBytes().decodeToString()).toBe("PARTIAL")
            reader.reset()
            expect(reader.drainLeftoverBytes().size).toBe(0)
        }

        it("evaluates sequence sets and UID sets including * wildcards and reversed ranges") {
            expect(ImapTokenizer.parseSequenceSet("1,3:5,8:*", 10)).toEqual(listOf(1, 3, 4, 5, 8, 9, 10))
            expect(ImapTokenizer.parseSequenceSet("5:3", 6)).toEqual(listOf(3, 4, 5))
            expect(ImapTokenizer.parseSequenceSet("1:*", 0)).toEqual(emptyList<Int>())
            expect(ImapTokenizer.matchesUidSet(12L, "10:15", 20L)).toBe(true)
            expect(ImapTokenizer.matchesUidSet(20L, "*", 20L)).toBe(true)
            expect(ImapTokenizer.matchesUidSet(9L, "10:15", 20L)).toBe(false)
        }
    }

    describe("ImapSearchCriteria serialization") {
        it("serializes all IMAP search AST nodes accurately") {
            val compound = ImapSearchCriteria.And(
                listOf(
                    ImapSearchCriteria.All,
                    ImapSearchCriteria.Unseen,
                    ImapSearchCriteria.Seen,
                    ImapSearchCriteria.Flagged,
                    ImapSearchCriteria.Unflagged,
                    ImapSearchCriteria.Deleted,
                    ImapSearchCriteria.Undeleted,
                    ImapSearchCriteria.Draft,
                    ImapSearchCriteria.Recent,
                    ImapSearchCriteria.New,
                    ImapSearchCriteria.Old,
                    ImapSearchCriteria.From("a@b"),
                    ImapSearchCriteria.To("c@d"),
                    ImapSearchCriteria.Cc("e@f"),
                    ImapSearchCriteria.Subject("hi \"there\""),
                    ImapSearchCriteria.Body("txt"),
                    ImapSearchCriteria.Text("all"),
                    ImapSearchCriteria.Header("X-Test", "1"),
                    ImapSearchCriteria.Larger(100),
                    ImapSearchCriteria.Smaller(500),
                    ImapSearchCriteria.Uid("1:10"),
                    ImapSearchCriteria.Not(ImapSearchCriteria.Deleted),
                    ImapSearchCriteria.Or(ImapSearchCriteria.Seen, ImapSearchCriteria.Flagged),
                    ImapSearchCriteria.Raw("SINCE 1-Jan-2026")
                )
            ).toImapString()
            expect(compound).toContain("SUBJECT \"hi \\\"there\\\"\"")
            expect(compound).toContain("HEADER \"X-Test\" \"1\"")
            expect(compound).toContain("NOT (DELETED)")
            expect(compound).toContain("OR (SEEN) (FLAGGED)")
            expect(ImapSearchCriteria.And(emptyList()).toImapString()).toBe("ALL")
        }
    }

    describe("InMemoryImapMailboxStore operations and error guards") {
        it("manages mailbox CRUD, subscriptions, flag stores, copy/move, expunge, and notifications") {
            val store = InMemoryImapMailboxStore()
            store.createMailbox("alice", "Projects")
            expect.suspending { store.createMailbox("alice", "Projects") }.rejects.toThrow("already exists")
            expect.suspending { store.deleteMailbox("alice", "INBOX") }.rejects.toThrow("INBOX")

            store.renameMailbox("alice", "Projects", "Work")
            store.unsubscribe("alice", "Work")
            expect(store.listSubscribed("alice", "", "*").map { it.name }).toEqual(listOf("INBOX"))
            store.subscribe("alice", "Work")
            expect(store.listMailboxes("alice", "", "%").map { it.name }).toEqual(listOf("INBOX", "Work"))

            val events = mutableListOf<ImapMailboxStore.MailboxEvent>()
            val sub = store.subscribeNotifications("alice", "INBOX") { events.add(it) }
            val uid1 = store.appendMessage("alice", "INBOX", "M1".encodeToByteArray(), setOf("\\Flagged"))
            val uid2 = store.appendMessage("alice", "INBOX", "M2".encodeToByteArray())
            expect(events).toHaveLength(2)

            store.storeFlags("alice", "INBOX", listOf(uid1), "+FLAGS", setOf("\\Seen"))
            store.storeFlags("alice", "INBOX", listOf(uid1), "-FLAGS", setOf("\\Flagged"))
            store.storeFlags("alice", "INBOX", listOf(uid2), "FLAGS", setOf("\\Deleted"))
            val msgs = store.getMessages("alice", "INBOX")
            expect(msgs[0].flags).toContain("\\Seen")
            expect(msgs[0].flags).not.toContain("\\Flagged")

            val copied = store.copyMessages("alice", "INBOX", "Work", listOf(uid1))
            expect(copied).toHaveLength(1)
            val expunged = store.expunge("alice", "INBOX")
            expect(expunged).toEqual(listOf(2))

            val moved = store.moveMessages("alice", "INBOX", "Work", listOf(uid1))
            expect(moved).toHaveLength(1)
            expect(store.getMessages("alice", "INBOX")).toHaveLength(0)
            expect(store.getMessages("alice", "Work")).toHaveLength(2)

            sub.dispose()
            store.deleteMailbox("alice", "Work")
            expect.suspending { store.selectMailbox("alice", "Work", false) }.rejects.toThrow("does not exist")
        }
    }
}
