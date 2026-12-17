package com.nexustools.knode.mail.imap

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.mail.common.MailAuthMechanism
import com.nexustools.knode.mail.common.MailAuthProvider
import com.nexustools.knode.mail.common.MailMessage
import com.nexustools.knode.mail.common.MailSecurityMode
import com.nexustools.knode.mail.common.MimeEncoder
import com.nexustools.knode.mail.common.MimeParser
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout

private suspend fun runImapLoop(block: suspend (KNodeEventLoop) -> Unit) {
    block(KNodeEventLoop.current())
}

private suspend fun generateImapTestCert(commonName: String = "localhost"): Pair<String, String> {
    val kp = KNodeCrypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048)).await()
    fun extractDer(pem: String): ByteArray {
        val b64 = pem.replace("\r\n", "\n").lineSequence()
            .filter { !it.startsWith("-----") && it.isNotBlank() }
            .joinToString("")
        return KNodeBuffer.from(b64, KNodeBufferEncoding.BASE64).toByteArray()
    }
    fun tlv(tag: Int, content: ByteArray): ByteArray {
        val len = content.size
        val lb = when {
            len < 128 -> byteArrayOf(len.toByte())
            len < 256 -> byteArrayOf(0x81.toByte(), len.toByte())
            else -> byteArrayOf(0x82.toByte(), (len ushr 8).toByte(), len.toByte())
        }
        val out = ByteArray(1 + lb.size + len)
        out[0] = tag.toByte()
        lb.copyInto(out, 1)
        content.copyInto(out, 1 + lb.size)
        return out
    }
    val spkiDer = extractDer(kp.publicKeyPem)
    val algSha256Rsa = tlv(0x30, tlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) + byteArrayOf(0x05, 0x00))
    val version = tlv(0xA0, byteArrayOf(0x02, 0x01, 0x02))
    val serial = tlv(0x02, byteArrayOf(0x01, 0x33, 0x44, 0x55))
    val rdnCn = tlv(0x31, tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x04, 0x03)) + tlv(0x0C, commonName.encodeToByteArray())))
    val name = tlv(0x30, rdnCn)
    val validity = tlv(0x30, tlv(0x17, "250101000000Z".encodeToByteArray()) + tlv(0x17, "350101000000Z".encodeToByteArray()))
    val sanVal = tlv(0x30, tlv(0x82, commonName.encodeToByteArray()) + tlv(0x87, byteArrayOf(127, 0, 0, 1)))
    val sanExt = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x11)) + tlv(0x04, sanVal))
    val basicConstraints = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x13)) + tlv(0x01, byteArrayOf(0xFF.toByte())) + tlv(0x04, tlv(0x30, byteArrayOf(0x01, 0x01, 0xFF.toByte()))))
    val exts = tlv(0xA3, tlv(0x30, basicConstraints + sanExt))
    val tbs = tlv(0x30, version + serial + algSha256Rsa + name + validity + name + spkiDer + exts)
    val sig = KNodeCrypto.sign("sha256", KNodeBuffer.wrap(tbs), kp.privateKeyPem).toByteArray()
    val certDer = tlv(0x30, tbs + algSha256Rsa + tlv(0x03, byteArrayOf(0x00) + sig))
    val b64 = KNodeBuffer.wrap(certDer).toString(KNodeBufferEncoding.BASE64)
    val certPem = buildString {
        append("-----BEGIN CERTIFICATE-----\n")
        for (i in b64.indices step 64) {
            append(b64, i, minOf(i + 64, b64.length)).append('\n')
        }
        append("-----END CERTIFICATE-----\n")
    }
    return certPem to kp.privateKeyPem
}

@JestSuite
val imapLoopbackSuite: JestSuiteNode = jestSuite("ImapLoopback") {
    describe("Live IMAP4rev1 client <-> server STARTTLS, CRUD, SEARCH, FETCH, pipelining, and IDLE") {
        it("supports STARTTLS, LOGIN, APPEND, SELECT, SEARCH, FETCH, STORE, COPY, MOVE, EXPUNGE, and pipelining") {
            runImapLoop { loop ->
                val (certPem, keyPem) = generateImapTestCert("localhost")
                val store = InMemoryImapMailboxStore()
                val server = ImapServer(
                    options = ImapServerOptions(
                        host = "127.0.0.1",
                        port = 0,
                        security = MailSecurityMode.STARTTLS_REQUIRED,
                        tlsOptions = KNodeTlsOptions(
                            cert = KNodeBuffer.from(certPem),
                            key = KNodeBuffer.from(keyPem)
                        ),
                        allowedAuthMechanisms = setOf(MailAuthMechanism.PLAIN, MailAuthMechanism.XOAUTH2)
                    ),
                    authProvider = MailAuthProvider.inMemory(mapOf("alice" to "imappass")),
                    mailboxStore = store,
                    eventLoop = loop
                )

                val addr = server.listenAwait()
                try {
                    val client = ImapClient(
                        options = ImapClientOptions(
                            host = "127.0.0.1",
                            port = addr.port,
                            security = MailSecurityMode.STARTTLS_REQUIRED,
                            tlsOptions = KNodeTlsConnectOptions(
                                ca = listOf(KNodeBuffer.from(certPem)),
                                servername = "localhost",
                                rejectUnauthorized = true
                            ),
                            username = "alice",
                            password = "imappass"
                        ),
                        eventLoop = loop
                    )

                    val caps = client.connectAwait()
                    expect(client.isTlsActive).toBeTruthy()
                    expect(caps).toContain("IDLE")
                    expect(caps).toContain("MOVE")
                    expect(caps).toContain("UIDPLUS")

                    client.createAwait("Archive")
                    val folders = client.listAwait()
                    expect(folders.map { it.name }).toContain("INBOX")
                    expect(folders.map { it.name }).toContain("Archive")

                    val msg1 = MimeEncoder.encode(
                        MailMessage.Builder()
                            .from("boss@knode.local")
                            .to("alice@knode.local")
                            .subject("Urgent Contract")
                            .text("Please review attachment.")
                            .build()
                    )
                    val msg2 = MimeEncoder.encode(
                        MailMessage.Builder()
                            .from("news@knode.local")
                            .to("alice@knode.local")
                            .subject("Weekly Digest")
                            .text("Nothing urgent here.")
                            .build()
                    )

                    client.appendAwait("INBOX", msg1, flags = listOf("\\Flagged"))
                    client.appendAwait("INBOX", msg2)

                    val selected = client.selectAwait("INBOX")
                    expect(selected.exists).toBe(2)

                    // Tagged pipelining: fire SEARCH + NOOP + FETCH concurrently
                    val searchP = client.search(ImapSearchCriteria.Subject("Contract"))
                    val noopP = client.noop()
                    val fetchP = client.fetch("1:2", "(UID FLAGS RFC822.SIZE BODY[])")
                    val combined = KNodePromise.all(listOf<KNodePromise<Any?>>(searchP, noopP, fetchP), loop).await()

                    @Suppress("UNCHECKED_CAST")
                    val matchedSeqs = combined[0] as List<Long>
                    expect(matchedSeqs).toEqual(listOf(1L))

                    @Suppress("UNCHECKED_CAST")
                    val fetched = combined[2] as List<ImapFetchItem>
                    expect(fetched).toHaveLength(2)
                    expect(fetched[0].flags).toContain("\\Flagged")
                    val parsed1 = MimeParser.parse(fetched[0].rawBody!!)
                    expect(parsed1.subject).toBe("Urgent Contract")

                    // Mark msg 2 Seen then Move msg 1 to Archive via UID MOVE
                    client.storeAwait("2", "+FLAGS", listOf("\\Seen"))
                    val uid1 = fetched[0].uid!!
                    val moveResp = client.moveAwait(uid1.toString(), "Archive", uid = true)
                    expect(moveResp.responseCode).toContain("COPYUID")

                    val inboxAfterMove = client.selectAwait("INBOX")
                    expect(inboxAfterMove.exists).toBe(1)

                    val archiveExam = client.examineAwait("Archive")
                    expect(archiveExam.readOnly).toBeTruthy()
                    expect(archiveExam.exists).toBe(1)

                    // Delete remaining INBOX message & EXPUNGE
                    client.selectAwait("INBOX")
                    client.storeAwait("1", "+FLAGS", listOf("\\Deleted"))
                    val expunged = client.expungeAwait()
                    expect(expunged).toEqual(listOf(1))
                    expect(client.statusAwait("INBOX").exists).toBe(0)

                    client.logoutAwait()
                } finally {
                    server.closeAwait()
                }
            }
        }

        it("supports AUTHENTICATE PLAIN/XOAUTH2, SUBSCRIBE/LSUB/RENAME/DELETE, COPY/CLOSE, ENVELOPE/BODYSTRUCTURE, SEARCH, and error responses") {
            runImapLoop { loop ->
                val store = InMemoryImapMailboxStore()
                val server = ImapServer(
                    options = ImapServerOptions(
                        host = "127.0.0.1",
                        port = 0,
                        security = MailSecurityMode.PLAIN,
                        allowedAuthMechanisms = setOf(MailAuthMechanism.PLAIN, MailAuthMechanism.XOAUTH2)
                    ),
                    authProvider = object : MailAuthProvider {
                        override suspend fun authenticatePlain(username: String, password: String) =
                            username == "alice" && password == "pw"
                        override suspend fun authenticateOAuth2(username: String, accessToken: String) =
                            username == "alice" && accessToken == "tok-123"
                    },
                    mailboxStore = store,
                    eventLoop = loop
                )
                val addr = server.listenAwait()
                try {
                    // 1. Bad credentials rejected
                    val badClient = ImapClient(
                        ImapClientOptions(host = "127.0.0.1", port = addr.port, security = MailSecurityMode.PLAIN, username = "alice", password = "wrong"),
                        loop
                    )
                    expect.suspending { badClient.connectAwait() }.rejects.toThrow("AUTHENTICATIONFAILED")
                    badClient.closeAwait()

                    // 2. XOAUTH2 login + full command matrix
                    val client = ImapClient(
                        ImapClientOptions(host = "127.0.0.1", port = addr.port, security = MailSecurityMode.PLAIN, username = "alice", accessToken = "tok-123"),
                        loop
                    )
                    client.connectAwait()
                    expect(client.isTlsActive).toBe(false)

                    client.createAwait("TempBox")
                    client.renameAwait("TempBox", "WorkBox")
                    client.subscribe("WorkBox").await()
                    expect(client.lsubAwait().map { it.name }).toContain("WorkBox")
                    client.unsubscribe("WorkBox").await()
                    expect(client.lsubAwait().map { it.name }).not.toContain("WorkBox")

                    val raw1 = com.nexustools.knode.mail.common.MimeEncoder.encode(
                        MailMessage.Builder()
                            .from("sender@knode.local")
                            .to("alice@knode.local")
                            .cc("cc@knode.local")
                            .subject("Alpha Report")
                            .header("X-Priority", "high")
                            .text("Body keyword needle")
                            .build()
                    )
                    client.appendAwait("INBOX", raw1)
                    client.selectAwait("INBOX")
                    client.check().await()

                    val searched = client.searchAwait(
                        ImapSearchCriteria.And(
                            listOf(
                                ImapSearchCriteria.From("sender"),
                                ImapSearchCriteria.To("alice"),
                                ImapSearchCriteria.Cc("cc"),
                                ImapSearchCriteria.Header("X-Priority", "high"),
                                ImapSearchCriteria.Body("needle"),
                                ImapSearchCriteria.Larger(10),
                                ImapSearchCriteria.Smaller(100_000)
                            )
                        )
                    )
                    expect(searched).toEqual(listOf(1L))

                    val fetchedFull = client.fetchAwait("1", "FULL")
                    expect(fetchedFull).toHaveLength(1)
                    expect(fetchedFull[0].rfc822Size).toBeGreaterThan(0L)

                    client.copyAwait("1", "WorkBox")
                    expect(client.statusAwait("WorkBox").exists).toBe(1)

                    // EXAMINE read-only rejects STORE & EXPUNGE with NO
                    client.examineAwait("WorkBox")
                    expect.suspending { client.expungeAwait() }.rejects.toThrow("read-only")
                    expect.suspending { client.storeAwait("1", "+FLAGS", listOf("\\Deleted")) }.rejects.toThrow("read-only")
                    client.closeMailboxAwait()

                    // Select WorkBox, mark \Deleted, CLOSE expunges silently
                    client.selectAwait("WorkBox")
                    client.storeAwait("1", "+FLAGS.SILENT", listOf("\\Deleted"))
                    client.closeMailboxAwait()
                    expect(client.statusAwait("WorkBox").exists).toBe(0)

                    client.deleteAwait("WorkBox")
                    // STARTTLS on PLAIN server -> BAD
                    expect.suspending { client.startTlsAwait() }.rejects.toThrow("STARTTLS")
                    client.logoutAwait()
                } finally {
                    server.closeAwait()
                }
            }
        }

        it("delivers real-time EXISTS push notifications while client is in IDLE") {
            runImapLoop { loop ->
                val store = InMemoryImapMailboxStore()
                val server = ImapServer(
                    options = ImapServerOptions(
                        host = "127.0.0.1",
                        port = 0,
                        security = MailSecurityMode.PLAIN
                    ),
                    authProvider = MailAuthProvider.inMemory(mapOf("alice" to "idlepass")),
                    mailboxStore = store,
                    eventLoop = loop
                )
                val addr = server.listenAwait()
                try {
                    val client = ImapClient(
                        options = ImapClientOptions(
                            host = "127.0.0.1",
                            port = addr.port,
                            security = MailSecurityMode.PLAIN,
                            username = "alice",
                            password = "idlepass"
                        ),
                        eventLoop = loop
                    )
                    client.connectAwait()
                    client.selectAwait("INBOX")

                    val existsPushed = CompletableDeferred<String>()
                    client.idleAwait { line ->
                        if (line.contains("EXISTS", ignoreCase = true) && !existsPushed.isCompleted) {
                            existsPushed.complete(line)
                        }
                    }

                    val incomingRaw = MimeEncoder.encode(
                        MailMessage.Builder()
                            .from("alert@knode.local")
                            .to("alice@knode.local")
                            .subject("Real-Time IDLE Push")
                            .text("Arrived during IDLE!")
                            .build()
                    )
                    store.appendMessage("alice", "INBOX", incomingRaw)

                    val pushedLine = withTimeout(5000L) { existsPushed.await() }
                    expect(pushedLine).toContain("1 EXISTS")

                    client.stopIdleAwait()
                    val items = client.fetchAwait("1", "(UID BODY[])")
                    expect(items).toHaveLength(1)
                    expect(MimeParser.parse(items[0].rawBody!!).subject).toBe("Real-Time IDLE Push")

                    // UID MOVE / UID COPY / EXPUNGE / rich search criteria (OR / NOT / Flagged / UID)
                    client.createAwait("Archive")
                    client.storeAwait("1", "+FLAGS", listOf("\\Flagged"))
                    val uids = client.searchAwait(
                        ImapSearchCriteria.Or(
                            ImapSearchCriteria.Flagged,
                            ImapSearchCriteria.Not(ImapSearchCriteria.Deleted)
                        ),
                        uid = true
                    )
                    expect(uids).toHaveLength(1)
                    client.copyAwait("${uids[0]}", "Archive", uid = true)
                    expect(client.statusAwait("Archive").exists).toBe(1)
                    client.moveAwait("${uids[0]}", "Archive", uid = true)
                    expect(client.statusAwait("Archive").exists).toBe(2)

                    client.selectAwait("Archive")
                    client.storeAwait("1", "+FLAGS", listOf("\\Deleted"))
                    val expunged = client.expungeAwait()
                    expect(expunged).toEqual(listOf(1))
                    client.logoutAwait()
                } finally {
                    server.closeAwait()
                }
            }
        }
    }
}
