package com.nexustools.knode.mail.smtp

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.mail.common.MailAuthMechanism
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.modules.net.KNodeNet
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

@JestSuite
val smtpRecipientValidationSuite: JestSuiteNode = jestSuite("SmtpRecipientValidation") {
    describe("RCPT TO recipient validator hook") {
        it("rejects unauthenticated relay and unknown recipients before DATA while accepting valid recipients") {
            val loop = KNodeEventLoop.current()
            val delivered = mutableListOf<List<String>>()
            val knownLocal = setOf("alice@local.test")

            val server = SmtpServer(
                options = SmtpServerOptions(
                    host = "127.0.0.1",
                    port = 0,
                    domain = "local.test",
                    allowedAuthMechanisms = setOf(MailAuthMechanism.PLAIN)
                ),
                authenticator = SmtpAuthenticator { _, user, pass ->
                    user == "alice" && pass == "secret"
                },
                deliveryHandler = SmtpDeliveryHandler { _, recipients, _, _ ->
                    delivered.add(recipients)
                    SmtpResponse.single(250, "2.0.0 Ok: queued")
                },
                eventLoop = loop,
                recipientValidator = SmtpRecipientValidator { _, rcptTo, session ->
                    when {
                        !rcptTo.endsWith("@local.test") && session.username == null ->
                            SmtpResponse.single(550, "5.7.1 Relay access denied")
                        rcptTo.endsWith("@local.test") && rcptTo !in knownLocal ->
                            SmtpResponse.single(550, "5.1.1 User unknown")
                        else -> null
                    }
                }
            )

            val addr = server.listenAwait()
            val sock = KNodeNet.connect(KNodeNetConnectOptions(port = addr.port, host = "127.0.0.1"))
            val connected = CompletableDeferred<Unit>()
            val pending = StringBuilder()
            var lineWaiter = CompletableDeferred<String>()

            sock.onConnect { connected.complete(Unit) }
            sock.onData { buf ->
                pending.append(buf.toString(KNodeBufferEncoding.UTF8))
                while (true) {
                    val idx = pending.indexOf("\r\n")
                    if (idx < 0) break
                    val line = pending.substring(0, idx)
                    pending.deleteRange(0, idx + 2)
                    // Only complete on final line of single/multi-line SMTP reply (space after 3-digit code)
                    if (line.length >= 4 && line[3] == ' ' && !lineWaiter.isCompleted) {
                        lineWaiter.complete(line)
                    }
                }
            }

            suspend fun sendCmd(cmd: String): String {
                lineWaiter = CompletableDeferred()
                sock.write(KNodeBuffer.from("$cmd\r\n", KNodeBufferEncoding.UTF8))
                return withTimeout(5_000L) { lineWaiter.await() }
            }

            try {
                withTimeout(5_000L) { connected.await() }
                expect(withTimeout(5_000L) { lineWaiter.await() }.startsWith("220")).toBe(true)

                expect(sendCmd("EHLO client.test").startsWith("250")).toBe(true)
                expect(sendCmd("MAIL FROM:<outsider@remote.test>").startsWith("250")).toBe(true)

                // Unauthenticated relay rejected at RCPT TO
                expect(sendCmd("RCPT TO:<victim@other.test>").startsWith("550")).toBe(true)
                // Unknown local recipient rejected at RCPT TO
                expect(sendCmd("RCPT TO:<nobody@local.test>").startsWith("550")).toBe(true)
                // DATA fails because no valid recipient was accepted
                expect(sendCmd("DATA").startsWith("503")).toBe(true)

                // Valid local recipient accepted and delivered
                expect(sendCmd("RCPT TO:<alice@local.test>").startsWith("250")).toBe(true)
                expect(sendCmd("DATA").startsWith("354")).toBe(true)
                expect(sendCmd("Subject: Hi\r\n\r\nHello\r\n.").startsWith("250")).toBe(true)
                expect(sendCmd("QUIT").startsWith("221")).toBe(true)

                expect(delivered).toEqual(listOf(listOf("alice@local.test")))
            } finally {
                sock.dispose()
                server.closeAwait()
            }
        }
    }
}
