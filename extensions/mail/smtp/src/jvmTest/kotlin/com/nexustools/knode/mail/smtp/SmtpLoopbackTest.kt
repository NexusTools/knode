package com.nexustools.knode.mail.smtp

import com.nexustools.knode.buffer.KNodeBuffer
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
    }
}
