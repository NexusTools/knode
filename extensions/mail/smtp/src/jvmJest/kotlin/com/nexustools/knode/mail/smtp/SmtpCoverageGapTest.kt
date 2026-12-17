package com.nexustools.knode.mail.smtp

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
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

private suspend fun generateGapSmtpCert(commonName: String = "localhost"): Pair<String, String> {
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
    val ser = tlv(0x02, byteArrayOf(0x01, 0x77, 0x88.toByte(), 0x99.toByte()))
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

@JestSuite("SmtpCoverageGap")
val smtpCoverageGapSuite: JestSuiteNode = jestSuite("SmtpCoverageGapTest") {

    it("covers SmtpClient IMPLICIT_TLS, CRAM-MD5/LOGIN/XOAUTH2 auth, and SmtpServerSession edge commands", timeoutMs = 20_000L) {
        val loop = KNodeEventLoop.current()
        val (certPem, keyPem) = generateGapSmtpCert("localhost")
        val delivered = mutableListOf<String>()

        val tlsSrv = SmtpServer(
            options = SmtpServerOptions(
                host = "127.0.0.1",
                port = 0,
                security = MailSecurityMode.IMPLICIT_TLS,
                tlsOptions = KNodeTlsOptions(cert = KNodeBuffer.from(certPem), key = KNodeBuffer.from(keyPem)),
                requireAuth = true
            ),
            authenticator = SmtpServer.authenticatorFrom(
                MailAuthProvider.inMemory(
                    users = mapOf("alice" to "pw123"),
                    oauthTokens = mapOf("alice" to "oauth-secret")
                )
            ),
            deliveryHandler = SmtpDeliveryHandler { from, rcpts, raw, _ ->
                delivered.add("$from->${rcpts.joinToString(",")}:${raw.size}")
                SmtpResponse.single(250, "2.0.0 OK")
            },
            eventLoop = loop
        )
        val tlsAddr = tlsSrv.listenAwait()
        try {
            val baseOpts = SmtpClientOptions(
                host = "127.0.0.1",
                port = tlsAddr.port,
                security = MailSecurityMode.IMPLICIT_TLS,
                tlsOptions = KNodeTlsConnectOptions(ca = listOf(KNodeBuffer.from(certPem)), servername = "localhost", rejectUnauthorized = true)
            )
            for (mech in listOf(MailAuthMechanism.PLAIN, MailAuthMechanism.LOGIN, MailAuthMechanism.CRAM_MD5, MailAuthMechanism.XOAUTH2)) {
                val c = SmtpClient(baseOpts, loop)
                c.connectAwait()
                expect(c.isTlsActive).toBe(true)
                c.authenticate(
                    username = "alice",
                    password = "pw123",
                    accessToken = "oauth-secret",
                    preferred = listOf(mech)
                ).await()
                val res = c.sendMailAwait(
                    MailMessage.Builder().from("alice@example.com").to("bob@example.com").subject("SMTP ${mech.name}").text("Body").build()
                )
                expect(res.finalResponse.code).toBe(250)
                expect(SmtpSendResult(res.messageId, res.acceptedRecipients, res.rejectedRecipients, res.finalResponse).acceptedRecipients.size).toBe(1)
                c.quitAwait()
            }
            expect(delivered.size).toBe(4)

            // Streaming delivery with dot-stuffing, 8BITMIME/SMTPUTF8, noop/rset/vrfy, and empty recipient rejection
            val streamClient = SmtpClient(baseOpts, loop)
            streamClient.connectAwait()
            streamClient.authenticate(
                username = "alice",
                password = "pw123",
                preferred = listOf(MailAuthMechanism.PLAIN)
            ).await()
            val bodyStream = Readable(KNodeStreamOptions(autoDestroy = false))
            bodyStream.push(KNodeBuffer.from("Subject: Stream\n\n.leading-dot\r"))
            bodyStream.push(KNodeBuffer.from("tail-no-crlf"))
            bodyStream.push(null)
            val streamRes = streamClient.sendStreamAwait(
                SmtpEnvelope(
                    mailFrom = "alice@example.com",
                    rcptTo = listOf("bob@example.com"),
                    use8BitMime = true,
                    useSmtpUtf8 = true
                ),
                bodyStream
            )
            expect(streamRes.finalResponse.code).toBe(250)
            expect(delivered.size).toBe(5)
            expect(streamClient.noop().await().code).toBe(250)
            expect(streamClient.vrfy("alice").await().code).toBe(252)
            expect(streamClient.rset().await().code).toBe(250)
            expect.suspending {
                streamClient.sendMailAwait(MailMessage.Builder().from("alice@example.com").subject("NoRcpt").text("x").build())
            }.rejects.toThrow(MailException::class)
            streamClient.quitAwait()
        } finally {
            tlsSrv.closeAwait()
        }

        // Plain server protocol edge paths: MAIL SIZE overflow, DATA overflow, VRFY, RSET, RCPT without MAIL
        val plainSrv = SmtpServer(
            options = SmtpServerOptions(
                host = "127.0.0.1",
                port = 0,
                security = MailSecurityMode.PLAIN,
                maxMessageSize = 64L
            ),
            eventLoop = loop
        )
        val plainAddr = plainSrv.listenAwait()
        val raw = KNodeNet.connect(KNodeNetConnectOptions(port = plainAddr.port, host = "127.0.0.1"))
        try {
            val connected = CompletableDeferred<Unit>()
            val transcript = StringBuilder()
            val closed = CompletableDeferred<Unit>()
            raw.onConnect { if (!connected.isCompleted) connected.complete(Unit) }
            raw.onError { err -> if (!connected.isCompleted) connected.completeExceptionally(err) }
            raw.onData { buf -> transcript.append(buf.toString(KNodeBufferEncoding.UTF8)) }
            raw.onEnd { if (!closed.isCompleted) closed.complete(Unit) }
            withTimeout(5_000L) { connected.await() }

            raw.write(KNodeBuffer.from("HELO test.local\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("VRFY alice\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("RCPT TO:<b@b.com>\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("MAIL FROM:<a@a.com> SIZE=999999\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("MAIL FROM:<a@a.com>\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("RCPT TO:<b@b.com>\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("RSET\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("MAIL FROM:<a@a.com>\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("RCPT TO:<b@b.com>\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("DATA\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("${"X".repeat(120)}\r\n.\r\n", KNodeBufferEncoding.UTF8))
            raw.write(KNodeBuffer.from("QUIT\r\n", KNodeBufferEncoding.UTF8))
            withTimeout(5_000L) { closed.await() }

            val out = transcript.toString()
            expect(out).toContain("252")
            expect(out).toContain("503")
            expect(out).toContain("552")
        } finally {
            raw.destroy()
            plainSrv.closeAwait()
        }
    }
}
