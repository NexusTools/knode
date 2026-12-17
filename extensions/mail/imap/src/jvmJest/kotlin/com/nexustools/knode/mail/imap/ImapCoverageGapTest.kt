package com.nexustools.knode.mail.imap

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.mail.common.MailAuthMechanism
import com.nexustools.knode.mail.common.MailAuthProvider
import com.nexustools.knode.mail.common.MailException
import com.nexustools.knode.mail.common.MailMessage
import com.nexustools.knode.mail.common.MailSecurityMode
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.net.KNodeNet
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

private suspend fun generateGapImapCert(commonName: String = "localhost"): Pair<String, String> {
    val kp = KNodeCrypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048)).await()
    fun extractDer(pem: String): ByteArray {
        val b64 = pem.replace("\r\n", "\n").lineSequence().filter { !it.startsWith("-----") && it.isNotBlank() }.joinToString("")
        return KNodeBuffer.from(b64, KNodeBufferEncoding.BASE64).toByteArray()
    }
    fun tlv(tag: Int, content: ByteArray): ByteArray {
        val len = content.size
        val lb = when {
            len < 128 -> byteArrayOf(len.toByte())
            len < 256 -> byteArrayOf(0x81.toByte(), len.toByte())
            else -> byteArrayOf(0x82.toByte(), (len ushr 8).toByte(), len.toByte())
        }
        return ByteArray(1 + lb.size + len).apply {
            this[0] = tag.toByte(); lb.copyInto(this, 1); content.copyInto(this, 1 + lb.size)
        }
    }
    val spki = extractDer(kp.publicKeyPem)
    val alg = tlv(0x30, tlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) + byteArrayOf(0x05, 0x00))
    val ver = tlv(0xA0, byteArrayOf(0x02, 0x01, 0x02))
    val ser = tlv(0x02, byteArrayOf(0x01, 0x55, 0x66, 0x77))
    val name = tlv(0x30, tlv(0x31, tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x04, 0x03)) + tlv(0x0C, commonName.encodeToByteArray()))))
    val valTime = tlv(0x30, tlv(0x17, "250101000000Z".encodeToByteArray()) + tlv(0x17, "350101000000Z".encodeToByteArray()))
    val san = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x11)) + tlv(0x04, tlv(0x30, tlv(0x82, commonName.encodeToByteArray()) + tlv(0x87, byteArrayOf(127, 0, 0, 1)))))
    val bc = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x13)) + tlv(0x01, byteArrayOf(0xFF.toByte())) + tlv(0x04, tlv(0x30, byteArrayOf(0x01, 0x01, 0xFF.toByte()))))
    val tbs = tlv(0x30, ver + ser + alg + name + valTime + name + spki + tlv(0xA3, tlv(0x30, bc + san)))
    val sig = KNodeCrypto.sign("sha256", KNodeBuffer.wrap(tbs), kp.privateKeyPem).toByteArray()
    val certDer = tlv(0x30, tbs + alg + tlv(0x03, byteArrayOf(0x00) + sig))
    val b64 = KNodeBuffer.wrap(certDer).toString(KNodeBufferEncoding.BASE64)
    val pem = buildString {
        append("-----BEGIN CERTIFICATE-----\n")
        for (i in b64.indices step 64) append(b64, i, minOf(i + 64, b64.length)).append('\n')
        append("-----END CERTIFICATE-----\n")
    }
    return pem to kp.privateKeyPem
}

@JestSuite("ImapCoverageGap")
val imapCoverageGapSuite: JestSuiteNode = jestSuite("ImapCoverageGapTest") {

    it("covers ImapFetchItem, ImapCommand, ImapTaggedResponse models, and Implicit TLS + APPEND/IDLE/FETCH/AUTHENTICATE", timeoutMs = 20_000L) {
        // Model equality/serialization
        val cmd = ImapCommand("A1", "fetch", listOf("1:*", "(FLAGS)"), uidPrefix = true)
        expect(cmd.canonicalName).toBe("FETCH")
        expect(cmd.serialize()).toBe("A1 UID FETCH 1:* (FLAGS)\r\n")

        val f1 = ImapFetchItem(1, uid = 10L, flags = setOf("\\Seen"), rawBody = byteArrayOf(1, 2), headerBytes = byteArrayOf(3), textBytes = byteArrayOf(4), envelopeSummary = "env", bodyStructure = "bs")
        val f2 = f1.copy(rawBody = byteArrayOf(1, 2), headerBytes = byteArrayOf(3), textBytes = byteArrayOf(4))
        expect(f1 == f2).toBe(true)
        expect(f1.hashCode()).toBe(f2.hashCode())
        expect(ImapTaggedResponse("A1", "OK", "Done").isOk).toBe(true)

        val loop = KNodeEventLoop.current()
        val (certPem, keyPem) = generateGapImapCert("localhost")
        val store = InMemoryImapMailboxStore()
        val sampleRaw = MailMessage.Builder()
            .from("a@example.com")
            .to("alice@example.com")
            .subject("IMAP Gap")
            .text("Body line")
            .build()
            .encode()
        store.appendMessage("alice", "INBOX", sampleRaw, setOf("\\Recent"), "14-Dec-2026 00:00:00 +0000")

        val server = ImapServer(
            options = ImapServerOptions(
                host = "127.0.0.1",
                port = 0,
                security = MailSecurityMode.IMPLICIT_TLS,
                tlsOptions = KNodeTlsOptions(cert = KNodeBuffer.from(certPem), key = KNodeBuffer.from(keyPem))
            ),
            authProvider = MailAuthProvider.inMemory(mapOf("alice" to "pw123"), mapOf("alice" to "tok-oauth")),
            mailboxStore = store,
            eventLoop = loop
        )
        val addr = server.listenAwait()
        val clientOpts = ImapClientOptions(
            host = "127.0.0.1",
            port = addr.port,
            security = MailSecurityMode.IMPLICIT_TLS,
            tlsOptions = KNodeTlsConnectOptions(
                ca = listOf(KNodeBuffer.from(certPem)),
                servername = "localhost",
                rejectUnauthorized = true
            )
        )
        try {
            val c1 = ImapClient(clientOpts, loop)
            c1.connectAwait()
            expect(c1.isTlsActive).toBe(true)
            c1.authenticateAwait(MailAuthMechanism.PLAIN, "alice", "pw123")
            expect(server.activeSessions.isNotEmpty()).toBe(true)
            c1.selectAwait("INBOX")

            val hdrsAndText = c1.fetchAwait("1", "(UID FLAGS RFC822.SIZE INTERNALDATE BODY[HEADER] BODY[TEXT])")
            expect(hdrsAndText.single().uid).toBe(1L)
            expect(hdrsAndText.single().headerBytes?.isNotEmpty()).toBe(true)

            c1.appendAwait("INBOX", sampleRaw, flags = listOf("\\Flagged"), internalDate = "14-Dec-2026 01:00:00 +0000")
            c1.check().await()
            c1.noopAwait()

            // IDLE receives push update when new message arrives
            val idleLine = CompletableDeferred<String>()
            c1.idleAwait { line ->
                if (line.contains("EXISTS") && !idleLine.isCompleted) idleLine.complete(line)
            }
            store.appendMessage("alice", "INBOX", sampleRaw)
            expect(withTimeout(5_000L) { idleLine.await() }).toContain("EXISTS")
            c1.stopIdle().await()

            c1.closeMailboxAwait()
            c1.logoutAwait()

            // XOAUTH2 authentication + unsupported CRAM-MD5 rejection + LOGIN coverage
            val c2 = ImapClient(clientOpts, loop)
            c2.connectAwait()
            c2.authenticateAwait(MailAuthMechanism.XOAUTH2, "alice", "tok-oauth")
            c2.logoutAwait()

            val c3 = ImapClient(clientOpts, loop)
            c3.connectAwait()
            var unsupportedMech = false
            try {
                c3.authenticateAwait(MailAuthMechanism.CRAM_MD5, "alice", "pw123")
            } catch (err: MailException) {
                unsupportedMech = err.message?.contains("CRAM_MD5") == true
            }
            expect(unsupportedMech).toBe(true)
            c3.loginAwait("alice", "pw123")
            c3.logoutAwait()

            // Unconnected command rejects cleanly
            var notConnErr: Throwable? = null
            try {
                c3.selectAwait("INBOX")
            } catch (t: Throwable) {
                notConnErr = t
            }
            expect(notConnErr is MailException).toBe(true)

            // Full IMAP folder lifecycle & UID operations (CREATE/RENAME/SUBSCRIBE/LSUB/LIST/STATUS/SEARCH/STORE/COPY/MOVE/EXPUNGE/EXAMINE/DELETE)
            val c4 = ImapClient(clientOpts, loop)
            c4.connectAwait()
            c4.loginAwait("alice", "pw123")
            c4.createAwait("Archive")
            c4.renameAwait("Archive", "Archived")
            c4.subscribe("Archived").await()
            expect(c4.lsubAwait().any { it.name == "Archived" }).toBe(true)
            c4.unsubscribe("Archived").await()
            expect(c4.listAwait().any { it.name == "Archived" }).toBe(true)
            expect(c4.statusAwait("INBOX").exists >= 2).toBe(true)

            c4.selectAwait("INBOX")
            expect(c4.searchAwait().isNotEmpty()).toBe(true)
            expect(c4.searchAwait(uid = true).isNotEmpty()).toBe(true)
            c4.storeAwait("1", "+FLAGS", listOf("\\Seen"))
            c4.storeAwait("1", "-FLAGS", listOf("\\Seen"))
            c4.copyAwait("1", "Archived")
            c4.storeAwait("1", "+FLAGS", listOf("\\Deleted"))
            c4.expungeAwait()
            c4.moveAwait("1", "Archived", uid = true)

            c4.examineAwait("Archived")
            expect.suspending { c4.expungeAwait() }.rejects.toThrow(MailException::class)
            c4.closeMailboxAwait()
            c4.deleteAwait("Archived")
            c4.logoutAwait()
        } finally {
            server.closeAwait()
        }

        // Plain IMAP server raw protocol error branches (unauthenticated, STARTTLS on PLAIN, invalid LOGIN/AUTH, unknown command)
        val plainSrv = ImapServer(
            options = ImapServerOptions(host = "127.0.0.1", port = 0, security = MailSecurityMode.PLAIN),
            authProvider = MailAuthProvider.inMemory(mapOf("alice" to "pw123")),
            eventLoop = loop
        )
        val plainAddr = plainSrv.listenAwait()
        val rawConnected = CompletableDeferred<Unit>()
        val rawDone = CompletableDeferred<String>()
        val rawTranscript = StringBuilder()
        val raw = KNodeNet.connect(KNodeNetConnectOptions(port = plainAddr.port, host = "127.0.0.1")) {
            if (!rawConnected.isCompleted) rawConnected.complete(Unit)
        }
        raw.onError { err -> if (!rawConnected.isCompleted) rawConnected.completeExceptionally(err) }
        raw.onData { buf -> rawTranscript.append(buf.toString(KNodeBufferEncoding.UTF8)) }
        raw.onEnd { if (!rawDone.isCompleted) rawDone.complete(rawTranscript.toString()) }
        try {
            withTimeout(5_000L) { rawConnected.await() }
            raw.write(KNodeBuffer.from("A1 SELECT INBOX\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("A2 STARTTLS\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("A3 AUTHENTICATE GSSAPI\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("A4 LOGIN alice wrong\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("A5 BADCMD\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("A6 LOGOUT\r\n", KNodeBufferEncoding.UTF8))
            val out = withTimeout(5_000L) { rawDone.await() }
            expect(out).toContain("A1 NO")
            expect(out).toContain("A2 BAD")
            expect(out).toContain("A3 NO")
            expect(out).toContain("A4 NO")
            expect(out).toContain("A6 OK")
        } finally {
            raw.destroy()
            plainSrv.closeAwait()
        }
    }
}
