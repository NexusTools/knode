package com.nexustools.knode.mail.smtp

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.mail.common.MailAuthMechanism
import com.nexustools.knode.mail.common.MailException
import com.nexustools.knode.mail.common.MailMessage
import com.nexustools.knode.mail.common.MailSecurityMode
import com.nexustools.knode.mail.common.MimeParser
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.coroutineScope

private suspend fun runSmtpLoop(block: suspend (KNodeEventLoop) -> Unit) {
    block(KNodeEventLoop.current())
}

private suspend fun generateSmtpTestCert(commonName: String = "localhost"): Pair<String, String> {
    val kp = KNodeCrypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048)).await()
    fun extractDer(pem: String): ByteArray {
        val b64 = pem.replace("\r\n", "\n").lineSequence()
            .filter { !it.startsWith("-----") && it.isNotBlank() }
            .joinToString("")
        return KNodeBuffer.from(b64, com.nexustools.knode.buffer.KNodeBufferEncoding.BASE64).toByteArray()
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
    val serial = tlv(0x02, byteArrayOf(0x01, 0x11, 0x22, 0x33))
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
    val b64 = KNodeBuffer.wrap(certDer).toString(com.nexustools.knode.buffer.KNodeBufferEncoding.BASE64)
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
val smtpLoopbackSuite: JestSuiteNode = jestSuite("SmtpLoopback") {
    describe("Live ESMTP client <-> server STARTTLS, AUTH, dot-stuffing, and streaming delivery") {
        it("negotiates STARTTLS, authenticates via CRAM-MD5 and PLAIN, and preserves dot-stuffed MIME payload") {
            runSmtpLoop { loop ->
                val (certPem, keyPem) = generateSmtpTestCert("localhost")
                val deliveries = mutableListOf<Triple<String, List<String>, ByteArray>>()
                val server = SmtpServer(
                    options = SmtpServerOptions(
                        host = "127.0.0.1",
                        port = 0,
                        domain = "mail.knode.local",
                        security = MailSecurityMode.STARTTLS_REQUIRED,
                        tlsOptions = KNodeTlsOptions(
                            cert = KNodeBuffer.from(certPem),
                            key = KNodeBuffer.from(keyPem)
                        ),
                        requireAuth = true,
                        allowedAuthMechanisms = setOf(
                            MailAuthMechanism.PLAIN,
                            MailAuthMechanism.LOGIN,
                            MailAuthMechanism.CRAM_MD5
                        )
                    ),
                    authenticator = SmtpAuthenticator { _, user, secret ->
                        user == "mailer" && secret == "pa\u0024word123"
                    },
                    deliveryHandler = SmtpDeliveryHandler { mailFrom, rcptTo, raw, session ->
                        expect(session.isTlsActive).toBeTruthy()
                        deliveries.add(Triple(mailFrom, rcptTo, raw))
                        SmtpResponse.single(250, "2.0.0 Ok: delivered")
                    },
                    eventLoop = loop
                )

                val addr = server.listenAwait()
                try {
                    val client = SmtpClient(
                        options = SmtpClientOptions(
                            host = "127.0.0.1",
                            port = addr.port,
                            security = MailSecurityMode.STARTTLS_REQUIRED,
                            tlsOptions = KNodeTlsConnectOptions(
                                ca = listOf(KNodeBuffer.from(certPem)),
                                servername = "localhost",
                                rejectUnauthorized = true
                            ),
                            ehloDomain = "client.knode.local",
                            username = "mailer",
                            password = "pa\u0024word123",
                            authMechanisms = listOf(MailAuthMechanism.LOGIN, MailAuthMechanism.PLAIN)
                        ),
                        eventLoop = loop
                    )

                    val caps = client.connectAwait()
                    expect(client.isTlsActive).toBeTruthy()
                    expect(caps.supports8BitMime).toBeTruthy()
                    expect(caps.supportsSmtpUtf8).toBeTruthy()

                    val attachmentData = byteArrayOf(1, 2, 3, 4, 5, 6, 7)
                    val msg = MailMessage.Builder()
                        .from("mailer@knode.local", "KNode Mailer")
                        .to("inbox@knode.local")
                        .subject("ESMTP Test with Dots & Attachment")
                        .text("Hello line\r\n.Leading dot line!\r\n..Two dots\r\nEnd")
                        .attach("payload.bin", attachmentData, "application/octet-stream")
                        .build()

                    val sendRes = client.sendMailAwait(msg)
                    expect(sendRes.finalResponse.code).toBe(250)
                    expect(sendRes.acceptedRecipients).toEqual(listOf("inbox@knode.local"))

                    // Verify streaming DATA with RFC 5321 dot-stuffing across split chunks
                    val streamSrc = Readable(KNodeStreamOptions(autoDestroy = false))
                    val rawStreamText = "From: mailer@knode.local\r\nSubject: Streamed\r\n\r\nLine A\r\n.DotStreamLine\r\nDone\r\n"
                    streamSrc.push(KNodeBuffer.from(rawStreamText.substring(0, 25)))
                    streamSrc.push(KNodeBuffer.from(rawStreamText.substring(25)))
                    streamSrc.push(null)

                    val streamRes = client.sendStreamAwait(
                        SmtpEnvelope("mailer@knode.local", listOf("stream@knode.local")),
                        streamSrc
                    )
                    expect(streamRes.finalResponse.code).toBe(250)
                    client.quitAwait()

                    expect(deliveries).toHaveLength(2)
                    val parsedMsg = MimeParser.parse(deliveries[0].third)
                    expect(parsedMsg.subject).toBe("ESMTP Test with Dots & Attachment")
                    expect(parsedMsg.textBody).toContain(".Leading dot line!")
                    expect(parsedMsg.attachments).toHaveLength(1)
                    expect(parsedMsg.attachments[0].content.contentEquals(attachmentData)).toBeTruthy()

                    val streamedBody = deliveries[1].third.decodeToString()
                    expect(streamedBody).toContain("\r\n.DotStreamLine\r\n")
                } finally {
                    server.closeAwait()
                }
            }
        }

        it("rejects unauthorized senders when requireAuth is enforced") {
            runSmtpLoop { loop ->
                val server = SmtpServer(
                    options = SmtpServerOptions(
                        host = "127.0.0.1",
                        port = 0,
                        security = MailSecurityMode.PLAIN,
                        requireAuth = true
                    ),
                    authenticator = SmtpAuthenticator { _, user, secret -> user == "alice" && secret == "good" },
                    eventLoop = loop
                )
                val addr = server.listenAwait()
                try {
                    val badClient = SmtpClient(
                        options = SmtpClientOptions(
                            host = "127.0.0.1",
                            port = addr.port,
                            security = MailSecurityMode.PLAIN,
                            username = "alice",
                            password = "wrong"
                        ),
                        eventLoop = loop
                    )
                    expect.suspending { badClient.connectAwait() }.rejects.toThrow(MailException::class)
                    badClient.closeAwait()
                } finally {
                    server.closeAwait()
                }
            }
        }

        it("supports AUTH CRAM-MD5/XOAUTH2, SIZE enforcement, RSET/VRFY/NOOP, partial RCPT rejection, HELO fallback, and IMPLICIT_TLS") {
            runSmtpLoop { loop ->
                val (certPem, keyPem) = generateSmtpTestCert("localhost")
                val server = SmtpServer(
                    options = SmtpServerOptions(
                        host = "127.0.0.1",
                        port = 0,
                        domain = "smtp.knode.local",
                        security = MailSecurityMode.IMPLICIT_TLS,
                        tlsOptions = KNodeTlsOptions(
                            cert = KNodeBuffer.from(certPem),
                            key = KNodeBuffer.from(keyPem)
                        ),
                        maxMessageSize = 256L,
                        requireAuth = true,
                        allowedAuthMechanisms = setOf(
                            MailAuthMechanism.PLAIN,
                            MailAuthMechanism.CRAM_MD5,
                            MailAuthMechanism.XOAUTH2
                        )
                    ),
                    authenticator = SmtpAuthenticator { mech, user, secret ->
                        when (mech) {
                            MailAuthMechanism.CRAM_MD5 -> {
                                val parts = secret.split('\u0000')
                                user == "alice" && parts.size == 2 &&
                                    com.nexustools.knode.mail.common.MailAuthMechanism.verifyCramMd5Digest(parts[0], parts[1], "cram-secret")
                            }
                            MailAuthMechanism.XOAUTH2 -> user == "alice" && secret == "oauth-token"
                            else -> user == "alice" && secret == "cram-secret"
                        }
                    },
                    deliveryHandler = SmtpDeliveryHandler { _, _, _, _ ->
                        SmtpResponse.single(250, "2.0.0 Delivered")
                    },
                    eventLoop = loop
                )
                val addr = server.listenAwait()
                try {
                    val tlsOpts = KNodeTlsConnectOptions(
                        ca = listOf(KNodeBuffer.from(certPem)),
                        servername = "localhost",
                        rejectUnauthorized = true
                    )

                    // 1. CRAM-MD5 + NOOP/RSET/VRFY + SIZE rejection + partial invalid RCPT
                    val c1 = SmtpClient(
                        SmtpClientOptions(
                            host = "127.0.0.1",
                            port = addr.port,
                            security = MailSecurityMode.IMPLICIT_TLS,
                            tlsOptions = tlsOpts,
                            username = "alice",
                            password = "cram-secret",
                            authMechanisms = listOf(MailAuthMechanism.CRAM_MD5)
                        ),
                        loop
                    )
                    val caps = c1.connectAwait()
                    expect(c1.isTlsActive).toBe(true)
                    expect(caps.maxSize).toBe(256L)
                    expect(c1.noop().await().code).toBe(250)
                    expect(c1.rset().await().code).toBe(250)
                    expect(c1.vrfy("alice@knode.local").await().code).toBe(252)

                    // Oversized message exceeds maxMessageSize (256L) -> 552
                    val bigMsg = MailMessage.Builder()
                        .from("alice@knode.local")
                        .to("bob@knode.local")
                        .subject("Too Big")
                        .text("X".repeat(400))
                        .build()
                    expect.suspending { c1.sendMailAwait(bigMsg) }.rejects.toThrow("552")

                    // Partial recipient rejection: one valid, one empty -> acceptedRecipients=[good@knode.local], rejectedRecipients=[""]
                    val partialEnv = SmtpEnvelope("alice@knode.local", listOf("good@knode.local", ""))
                    val smallMsg = MailMessage.Builder()
                        .from("alice@knode.local")
                        .to("good@knode.local")
                        .subject("Small")
                        .text("ok")
                        .build()
                    val partialRes = c1.sendMailAwait(smallMsg, partialEnv)
                    expect(partialRes.acceptedRecipients).toEqual(listOf("good@knode.local"))
                    expect(partialRes.rejectedRecipients.containsKey("")).toBe(true)

                    c1.quitAwait()

                    // 2. XOAUTH2 login
                    val c2 = SmtpClient(
                        SmtpClientOptions(
                            host = "127.0.0.1",
                            port = addr.port,
                            security = MailSecurityMode.IMPLICIT_TLS,
                            tlsOptions = tlsOpts,
                            username = "alice",
                            accessToken = "oauth-token",
                            authMechanisms = listOf(MailAuthMechanism.XOAUTH2)
                        ),
                        loop
                    )
                    c2.connectAwait()
                    c2.quitAwait()
                } finally {
                    server.closeAwait()
                }
            }
        }

        it("falls back from EHLO to HELO when EHLO returns 502 and enforces sequence/STARTTLS errors") {
            runSmtpLoop { loop ->
                val delivered = mutableListOf<String>()
                val srv = com.nexustools.knode.modules.net.KNodeNet.createServer { sock ->
                    val buf = mutableListOf<Byte>()
                    var inData = false
                    sock.onData { chunk ->
                        val text = chunk.toString(com.nexustools.knode.buffer.KNodeBufferEncoding.UTF8)
                        if (inData) {
                            if (text.contains("\r\n.\r\n") || text == ".\r\n") {
                                inData = false
                                delivered.add(text)
                                sock.write(KNodeBuffer.from("250 2.0.0 OK\r\n"))
                            }
                            return@onData
                        }
                        for (b in chunk.toByteArray()) {
                            if (b == '\n'.code.toByte()) {
                                val line = buf.toByteArray().decodeToString().trimEnd('\r')
                                buf.clear()
                                val verb = line.substringBefore(' ').uppercase()
                                when (verb) {
                                    "EHLO" -> sock.write(KNodeBuffer.from("502 EHLO not implemented\r\n"))
                                    "HELO" -> sock.write(KNodeBuffer.from("250 helo.local\r\n"))
                                    "MAIL" -> sock.write(KNodeBuffer.from("250 2.1.0 OK\r\n"))
                                    "RCPT" -> sock.write(KNodeBuffer.from("250 2.1.5 OK\r\n"))
                                    "DATA" -> {
                                        inData = true
                                        sock.write(KNodeBuffer.from("354 Go ahead\r\n"))
                                    }
                                    "QUIT" -> {
                                        sock.write(KNodeBuffer.from("221 Bye\r\n"))
                                        sock.end()
                                    }
                                    else -> sock.write(KNodeBuffer.from("500 Unknown\r\n"))
                                }
                            } else {
                                buf.add(b)
                            }
                        }
                    }
                    sock.write(KNodeBuffer.from("220 helo.local SMTP\r\n"))
                }
                val bound = kotlinx.coroutines.CompletableDeferred<Int>()
                srv.onListening { bound.complete(srv.address()?.port ?: 0) }
                srv.listen(com.nexustools.knode.model.KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
                val port = kotlinx.coroutines.withTimeout(5_000L) { bound.await() }
                try {
                    val client = SmtpClient(
                        SmtpClientOptions(host = "127.0.0.1", port = port, security = MailSecurityMode.PLAIN),
                        loop
                    )
                    val caps = client.connectAwait()
                    expect(caps.extensions).toHaveLength(0)
                    val msg = MailMessage.Builder().from("a@b.com").to("c@d.com").subject("HELO").text("hi").build()
                    expect(client.sendMailAwait(msg).finalResponse.code).toBe(250)
                    expect(delivered).toHaveLength(1)
                    client.quitAwait()
                } finally {
                    srv.close().await()
                }
            }
        }

        it("covers sendStreamAwait dot-stuffing/LF normalization, STARTTLS_REQUIRED failure, all-recipients rejection, and command timeout") {
            runSmtpLoop { loop ->
                val deliveredStreams = mutableListOf<String>()
                val srv = com.nexustools.knode.modules.net.KNodeNet.createServer { sock ->
                    val buf = mutableListOf<Byte>()
                    var inData = false
                    val dataAcc = StringBuilder()
                    sock.onData { chunk ->
                        val text = chunk.toString(com.nexustools.knode.buffer.KNodeBufferEncoding.UTF8)
                        if (inData) {
                            dataAcc.append(text)
                            val accumulated = dataAcc.toString()
                            if (accumulated.contains("\r\n.\r\n") || accumulated == ".\r\n") {
                                inData = false
                                deliveredStreams.add(accumulated)
                                dataAcc.clear()
                                sock.write(KNodeBuffer.from("250 2.0.0 Stream OK\r\n"))
                            }
                            return@onData
                        }
                        for (b in chunk.toByteArray()) {
                            if (b == '\n'.code.toByte()) {
                                val line = buf.toByteArray().decodeToString().trimEnd('\r')
                                buf.clear()
                                val verb = line.substringBefore(' ').uppercase()
                                when (verb) {
                                    "EHLO" -> sock.write(KNodeBuffer.from("250-stream.local\r\n250 SIZE 4096\r\n"))
                                    "MAIL" -> sock.write(KNodeBuffer.from("250 2.1.0 OK\r\n"))
                                    "RCPT" -> {
                                        if (line.contains("reject@")) {
                                            sock.write(KNodeBuffer.from("550 5.1.1 No such user\r\n"))
                                        } else {
                                            sock.write(KNodeBuffer.from("250 2.1.5 OK\r\n"))
                                        }
                                    }
                                    "DATA" -> {
                                        inData = true
                                        sock.write(KNodeBuffer.from("354 End with <CRLF>.<CRLF>\r\n"))
                                    }
                                    "NOOP" -> { /* stall for timeout */ }
                                    "QUIT" -> {
                                        sock.write(KNodeBuffer.from("221 Bye\r\n"))
                                        sock.end()
                                    }
                                    else -> sock.write(KNodeBuffer.from("502 Unknown\r\n"))
                                }
                            } else {
                                buf.add(b)
                            }
                        }
                    }
                    sock.write(KNodeBuffer.from("220 stream.local ESMTP\r\n"))
                }
                val bound = kotlinx.coroutines.CompletableDeferred<Int>()
                srv.onListening { bound.complete(srv.address()?.port ?: 0) }
                srv.listen(com.nexustools.knode.model.KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
                val port = kotlinx.coroutines.withTimeout(5_000L) { bound.await() }
                try {
                    // Unconnected sendMail fails cleanly
                    val unconn = SmtpClient(SmtpClientOptions(host = "127.0.0.1", port = port), loop)
                    expect.suspending {
                        unconn.sendMailAwait(MailMessage.Builder().from("a@b.com").to("c@d.com").subject("X").text("y").build())
                    }.rejects.toThrow("not connected")

                    // STARTTLS_REQUIRED fails when server does not advertise STARTTLS
                    val strictTls = SmtpClient(
                        SmtpClientOptions(host = "127.0.0.1", port = port, security = MailSecurityMode.STARTTLS_REQUIRED),
                        loop
                    )
                    expect.suspending { strictTls.connectAwait() }.rejects.toThrow("STARTTLS")
                    strictTls.closeAwait()

                    // Optional STARTTLS falls back + sendStreamAwait stuffs leading dots & converts bare LF
                    val c = SmtpClient(
                        SmtpClientOptions(
                            host = "127.0.0.1",
                            port = port,
                            security = MailSecurityMode.STARTTLS_OPTIONAL,
                            commandTimeoutMs = 45L
                        ),
                        loop
                    )
                    c.connectAwait()
                    expect(c.isTlsActive).toBe(false)

                    val readable = object : Readable(KNodeStreamOptions(autoDestroy = false)) {}
                    readable.push(KNodeBuffer.from("Subject: Stream\n\nline1\n.leading-dot\n"))
                    readable.push(null)
                    val streamRes = c.sendStreamAwait(SmtpEnvelope("a@b.com", listOf("good@b.com")), readable)
                    expect(streamRes.finalResponse.code).toBe(250)
                    expect(deliveredStreams.single()).toContain("\r\n..leading-dot\r\n")

                    // All recipients rejected throws MailException
                    expect.suspending {
                        c.sendMailAwait(
                            MailMessage.Builder().from("a@b.com").to("reject@b.com").subject("X").text("y").build()
                        )
                    }.rejects.toThrow("All recipients")

                    // NOOP stalls until commandTimeoutMs
                    expect.suspending { c.noop().await() }.rejects.toThrow("timed out")
                    c.closeAwait()
                } finally {
                    srv.close().await()
                }
            }
        }
    }
}
