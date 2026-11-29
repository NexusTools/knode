package com.nexustools.knode.mail.pop3

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.mail.common.MailAuthMechanism
import com.nexustools.knode.mail.common.MailAuthProvider
import com.nexustools.knode.mail.common.MailMessage
import com.nexustools.knode.mail.common.MailSecurityMode
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.coroutineScope

private suspend fun runPop3Loop(block: suspend (KNodeEventLoop) -> Unit) {
    block(KNodeEventLoop.current())
}

private suspend fun generatePop3TestCert(commonName: String = "localhost"): Pair<String, String> {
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
    val serial = tlv(0x02, byteArrayOf(0x01, 0x22, 0x33, 0x44))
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

val pop3LoopbackSuite: JestSuiteNode = jestSuite("Pop3Loopback") {
    describe("Live POP3 client <-> server STLS, APOP/AUTH, UIDL, dot-unstuffed RETR, and transactional DELE") {
        it("authenticates over STLS with APOP, streams RETR with dot-unstuffing, and honors RSET vs QUIT") {
            runPop3Loop { loop ->
                val (certPem, keyPem) = generatePop3TestCert("localhost")
                val store = InMemoryPop3MailboxStore()
                val msg1 = MailMessage.Builder()
                    .from("alice@knode.local")
                    .to("bob@knode.local")
                    .subject("First POP3 Message")
                    .text("Line 1\r\n.Dot prefixed line\r\nLine 3\r\nLine 4")
                    .build()
                val msg2 = MailMessage.Builder()
                    .from("carol@knode.local")
                    .to("bob@knode.local")
                    .subject("Second POP3 Message")
                    .text("Keep me around!")
                    .build()

                val uid1 = store.addMessage("bob", msg1)
                val uid2 = store.addMessage("bob", msg2)

                val server = Pop3Server(
                    options = Pop3ServerOptions(
                        host = "127.0.0.1",
                        port = 0,
                        bannerHost = "pop3.knode.local",
                        security = MailSecurityMode.STARTTLS_REQUIRED,
                        tlsOptions = KNodeTlsOptions(
                            cert = KNodeBuffer.from(certPem),
                            key = KNodeBuffer.from(keyPem)
                        ),
                        enableApop = true
                    ),
                    authProvider = MailAuthProvider.inMemory(mapOf("bob" to "popsecret")),
                    mailboxStore = store,
                    eventLoop = loop
                )

                val addr = server.listenAwait()
                try {
                    val client = Pop3Client(
                        options = Pop3ClientOptions(
                            host = "127.0.0.1",
                            port = addr.port,
                            security = MailSecurityMode.STARTTLS_REQUIRED,
                            tlsOptions = KNodeTlsConnectOptions(
                                ca = listOf(KNodeBuffer.from(certPem)),
                                servername = "localhost",
                                rejectUnauthorized = true
                            ),
                            username = "bob",
                            password = "popsecret",
                            useApopIfAvailable = true
                        ),
                        eventLoop = loop
                    )

                    val greeting = client.connectAwait()
                    expect(greeting.extractApopTimestamp()).toBeNotNull()
                    expect(client.isTlsActive).toBeTruthy()
                    expect(client.capabilities).toContain("UIDL")

                    val stat = client.statAwait()
                    expect(stat.messageCount).toBe(2)

                    val listAll = client.listAwait()
                    expect(listAll).toHaveLength(2)
                    expect(client.listAwait(1).sizeOctets).toBe(listAll[0].sizeOctets)

                    val uidls = client.uidlAwait()
                    expect(uidls.map { it.uid }).toEqual(listOf(uid1, uid2))

                    val retrieved = client.retrMessageAwait(1)
                    expect(retrieved.subject).toBe("First POP3 Message")
                    expect(retrieved.textBody).toContain(".Dot prefixed line")

                    val streamed = client.retrStream(1).readAll().await().toByteArray().decodeToString()
                    expect(streamed).toContain(".Dot prefixed line")

                    val topBytes = client.topAwait(1, 2).decodeToString()
                    expect(topBytes).toContain("Subject: First POP3 Message")
                    expect(topBytes).toContain("Line 1")

                    // Mark #1 deleted then RSET -> both remain
                    client.deleAwait(1)
                    expect(client.statAwait().messageCount).toBe(1)
                    client.rsetAwait()
                    expect(client.statAwait().messageCount).toBe(2)

                    // Mark #1 deleted again then QUIT -> UPDATE commits deletion of #1 ONLY
                    client.deleAwait(1)
                    client.quitAwait()

                    val remaining = store.getMessages("bob")
                    expect(remaining.map { it.uid }).toEqual(listOf(uid2))
                } finally {
                    server.closeAwait()
                }
            }
        }

        it("discards DELE marks on abrupt disconnect and supports SASL CRAM-MD5") {
            runPop3Loop { loop ->
                val store = InMemoryPop3MailboxStore()
                val raw = "From: a@b\r\nSubject: Drop Test\r\n\r\nBody\r\n".encodeToByteArray()
                val uid = store.addMessage("bob", raw)

                val server = Pop3Server(
                    options = Pop3ServerOptions(
                        host = "127.0.0.1",
                        port = 0,
                        security = MailSecurityMode.PLAIN,
                        enableApop = false,
                        allowedAuthMechanisms = setOf(MailAuthMechanism.CRAM_MD5, MailAuthMechanism.PLAIN)
                    ),
                    authProvider = MailAuthProvider.inMemory(mapOf("bob" to "secret99")),
                    mailboxStore = store,
                    eventLoop = loop
                )

                val addr = server.listenAwait()
                try {
                    val client = Pop3Client(
                        options = Pop3ClientOptions(
                            host = "127.0.0.1",
                            port = addr.port,
                            security = MailSecurityMode.PLAIN
                        ),
                        eventLoop = loop
                    )
                    client.connectAwait()
                    client.authenticateAwait("bob", password = "secret99", preferred = listOf(MailAuthMechanism.CRAM_MD5))
                    client.deleAwait(1)
                    // Close without QUIT -> must rollback deletion
                    client.closeAwait()
                    expect(store.getMessages("bob").map { it.uid }).toEqual(listOf(uid))
                } finally {
                    server.closeAwait()
                }
            }
        }
    }
}
