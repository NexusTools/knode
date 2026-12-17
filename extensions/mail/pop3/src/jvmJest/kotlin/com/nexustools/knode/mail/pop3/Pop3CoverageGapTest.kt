package com.nexustools.knode.mail.pop3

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

private suspend fun generateGapPop3Cert(commonName: String = "localhost"): Pair<String, String> {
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
    val ser = tlv(0x02, byteArrayOf(0x01, 0x44, 0x55, 0x66))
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

@JestSuite("Pop3CoverageGap")
val pop3CoverageGapSuite: JestSuiteNode = jestSuite("Pop3CoverageGapTest") {

    it("covers Pop3Client CAPA, PLAIN/CRAM-MD5/LOGIN/XOAUTH2, IMPLICIT_TLS, and InMemoryPop3MailboxStore deletion errors", timeoutMs = 20_000L) {
        val store = InMemoryPop3MailboxStore()
        val m1 = "Subject: One\r\n\r\nFirst".encodeToByteArray()
        val m2 = "Subject: Two\r\n\r\nSecond".encodeToByteArray()
        store.addMessage("alice", m1, uid = "uid-1")
        store.addMessage("alice", m2, uid = "uid-2")
        expect(store.getMessages("alice").size).toBe(2)

        val loop = KNodeEventLoop.current()
        val (certPem, keyPem) = generateGapPop3Cert("localhost")
        val server = Pop3Server(
            options = Pop3ServerOptions(
                host = "127.0.0.1",
                port = 0,
                security = MailSecurityMode.IMPLICIT_TLS,
                tlsOptions = KNodeTlsOptions(cert = KNodeBuffer.from(certPem), key = KNodeBuffer.from(keyPem)),
                enableApop = true
            ),
            authProvider = MailAuthProvider.inMemory(mapOf("alice" to "pw123"), mapOf("alice" to "oauth-tok")),
            mailboxStore = store,
            eventLoop = loop
        )
        val addr = server.listenAwait()
        val opts = Pop3ClientOptions(
            host = "127.0.0.1",
            port = addr.port,
            security = MailSecurityMode.IMPLICIT_TLS,
            tlsOptions = KNodeTlsConnectOptions(ca = listOf(KNodeBuffer.from(certPem)), servername = "localhost", rejectUnauthorized = true)
        )
        try {
            val c1 = Pop3Client(opts, loop)
            c1.connectAwait()
            expect(c1.isTlsActive).toBe(true)
            val caps = c1.capa().await()
            expect(caps.any { it.startsWith("SASL") }).toBe(true)
            expect(server.activeSessions.isNotEmpty()).toBe(true)

            c1.authenticateAwait("alice", password = "pw123", preferred = listOf(MailAuthMechanism.PLAIN))
            expect(c1.statAwait().messageCount).toBe(2)
            expect(c1.listAwait().size).toBe(2)
            expect(c1.listAwait(1).messageNumber).toBe(1)
            expect(c1.uidlAwait().size).toBe(2)
            expect(c1.uidlAwait(1).uid).toBe("uid-1")
            expect(c1.retrAwait(1).decodeToString()).toContain("First")
            expect(c1.retrMessageAwait(1).subject).toBe("One")
            expect(c1.retrStream(2).readAll().await().toString(KNodeBufferEncoding.UTF8)).toContain("Second")
            c1.topAwait(1, 5)
            c1.deleAwait(1)
            expect.suspending { c1.deleAwait(1) }.rejects.toThrow(MailException::class)
            c1.rsetAwait()
            c1.deleAwait(2)
            c1.noopAwait()
            c1.quitAwait()
            expect(store.getMessages("alice").map { it.uid }).toEqual(listOf("uid-1"))

            // CRAM-MD5 & LOGIN & XOAUTH2 & AUTH LOGIN & APOP fallback
            val c2 = Pop3Client(opts, loop)
            c2.connectAwait()
            c2.authenticateAwait("alice", password = "pw123", preferred = listOf(MailAuthMechanism.CRAM_MD5))
            c2.quitAwait()

            val c3 = Pop3Client(opts, loop)
            c3.connectAwait()
            expect.suspending { c3.apopAwait("alice", "wrong") }.rejects.toThrow(MailException::class)
            c3.authenticateAwait("alice", accessToken = "oauth-tok", preferred = listOf(MailAuthMechanism.XOAUTH2))
            c3.quitAwait()

            val c4 = Pop3Client(opts, loop)
            c4.connectAwait()
            c4.authenticateAwait("alice", password = "pw123", preferred = listOf(MailAuthMechanism.LOGIN))
            expect.suspending { c4.stlsAwait() }.rejects.toThrow(MailException::class)
            c4.quitAwait()

            // Store commitDeletions preserves non-deleted UIDs
            store.addMessage("alice", m2, uid = "uid-2")
            store.commitDeletions("alice", setOf("uid-1"))
            expect(store.getMessages("alice").map { it.uid }).toEqual(listOf("uid-2"))
            store.clear("alice")
            expect(store.getMessages("alice").isEmpty()).toBe(true)
        } finally {
            server.closeAwait()
        }

        // Plain POP3 server raw protocol error branches (empty command, PASS before USER, APOP disabled, STLS unavailable, STAT in AUTHORIZATION)
        val plainPop = Pop3Server(
            options = Pop3ServerOptions(host = "127.0.0.1", port = 0, security = MailSecurityMode.PLAIN, enableApop = false),
            authProvider = MailAuthProvider.inMemory(mapOf("alice" to "pw123")),
            eventLoop = loop
        )
        val plainAddr = plainPop.listenAwait()
        val rawConnected = CompletableDeferred<Unit>()
        val transcript = StringBuilder()
        val closed = CompletableDeferred<String>()
        val raw = KNodeNet.connect(KNodeNetConnectOptions(port = plainAddr.port, host = "127.0.0.1")) {
            if (!rawConnected.isCompleted) rawConnected.complete(Unit)
        }
        raw.onError { err -> if (!rawConnected.isCompleted) rawConnected.completeExceptionally(err) }
        raw.onData { buf -> transcript.append(buf.toString(KNodeBufferEncoding.UTF8)) }
        raw.onEnd { if (!closed.isCompleted) closed.complete(transcript.toString()) }
        try {
            withTimeout(5_000L) { rawConnected.await() }
            raw.write(KNodeBuffer.from("\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("PASS orphan\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("APOP alice deadbeef\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("STLS\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("STAT\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("USER alice\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("PASS wrong\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("QUIT\r\n", KNodeBufferEncoding.UTF8))
            val out = withTimeout(5_000L) { closed.await() }
            expect(out).toContain("-ERR empty command")
            expect(out).toContain("-ERR issue USER first")
            expect(out).toContain("-ERR APOP disabled")
            expect(out).toContain("-ERR STLS not available")
            expect(out).toContain("-ERR authentication failed")
        } finally {
            raw.destroy()
            plainPop.closeAwait()
        }
    }
}
