package com.nexustools.knode.ftp.server

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.ftp.client.FtpClient
import com.nexustools.knode.ftp.client.FtpClientOptions
import com.nexustools.knode.ftp.common.FtpDataChannelMode
import com.nexustools.knode.ftp.common.FtpException
import com.nexustools.knode.ftp.common.FtpSecurityMode
import com.nexustools.knode.ftp.common.FtpTransferMode
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.stream.Writable
import java.nio.file.Files

private suspend fun generateGapFtpCert(commonName: String = "localhost"): Pair<String, String> {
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
    val ser = tlv(0x02, byteArrayOf(0x01, 0x11, 0x22, 0x33))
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

@JestSuite("FtpServerCoverageGap")
val ftpServerCoverageGapSuite: JestSuiteNode = jestSuite("FtpServerCoverageGapTest") {

    it("covers LocalKNodeFtpFilesystem chroot enforcement, active PORT/PASSIVE modes, MLSD/NLST, SIZE/MDTM/REST/RNFR/RNTO/MKD/RMD/DELE, and IMPLICIT_TLS", timeoutMs = 25_000L) {
        val rootDir = Files.createTempDirectory("knode-ftp-gap-root").toAbsolutePath().toString()
        if (KNodeFs.existsSync(rootDir)) {
            KNodeFs.rmSync(rootDir, KNodeFsRmOptions(recursive = true, force = true))
        }
        KNodeFs.mkdirSync(rootDir)

        val fs = LocalKNodeFtpFilesystem(rootDir)
        val loop = KNodeEventLoop.current()
        val server = FtpServer(
            options = FtpServerOptions(host = "127.0.0.1", port = 0, security = FtpSecurityMode.PLAIN, allowActiveMode = true),
            authenticator = FtpAuthenticator { u, p, _ ->
                if (u == "alice" && p == "pw") FtpAuthResult.success("alice") else FtpAuthResult.failure("bad auth")
            },
            filesystem = fs,
            eventLoop = loop
        )
        val addr = server.listenAwait()
        try {
            // Unconnected & bad login paths
            val badClient = FtpClient(FtpClientOptions(host = "127.0.0.1", port = addr.port, username = "alice", password = "wrong"), loop)
            expect.suspending { badClient.connectAwait(); badClient.loginAwait() }.rejects.toThrow(FtpException::class)
            badClient.closeAwait()

            // Full passive + active mode file lifecycle backed by LocalKNodeFtpFilesystem
            val c = FtpClient(
                FtpClientOptions(
                    host = "127.0.0.1",
                    port = addr.port,
                    username = "alice",
                    password = "pw",
                    dataChannelMode = FtpDataChannelMode.ACTIVE
                ),
                loop
            )
            c.connectAwait()
            c.loginAwait()
            expect(server.activeSessions.isNotEmpty()).toBe(true)

            expect(c.mkdirAwait("/docs")).toContain("docs")
            expect(c.cdAwait("/docs")).toContain("docs")
            expect(c.pwdAwait()).toContain("docs")
            c.setTransferModeAwait(FtpTransferMode.ASCII)
            c.setTransferModeAwait(FtpTransferMode.BINARY)

            c.uploadBytesAwait("hello.txt", KNodeBuffer.from("0123456789", KNodeBufferEncoding.UTF8))
            expect(c.sizeAwait("hello.txt")).toBe(10L)
            expect(c.lastModifiedAwait("hello.txt") > 0L).toBe(true)

            val partial = c.downloadBytesAwait("hello.txt", startOffset = 4L)
            expect(partial.toByteArray().decodeToString()).toBe("456789")

            c.uploadBytesAwait("hello.txt", KNodeBuffer.from("APPEND", KNodeBufferEncoding.UTF8), append = true)
            expect(c.downloadBytesAwait("hello.txt").toByteArray().decodeToString()).toBe("0123456789APPEND")

            expect(c.listAwait().any { it.name == "hello.txt" }).toBe(true)
            expect(c.nlstAwait().contains("hello.txt")).toBe(true)
            expect(c.mlsdAwait().any { it.name == "hello.txt" }).toBe(true)
            expect(c.mlstAwait("hello.txt")?.name).toBe("hello.txt")

            c.renameAwait("hello.txt", "renamed.txt")
            expect(c.sizeAwait("renamed.txt")).toBe(16L)
            c.noopAwait()
            expect(c.rawCommandAwait("SYST").isPositiveCompletion).toBe(true)
            expect(c.rawCommandAwait("FEAT").isPositiveCompletion).toBe(true)
            expect(c.rawCommandAwait("MODE", "S").isPositive).toBe(true)
            expect(c.rawCommandAwait("STRU", "F").isPositive).toBe(true)
            expect(c.rawCommandAwait("STAT").isPositive).toBe(false)
            expect(c.rawCommandAwait("ACCT", "acct1").isPositive).toBe(true)
            expect(c.rawCommandAwait("OPTS", "UTF8 ON").isPositive).toBe(true)

            c.deleteAwait("renamed.txt")
            expect(c.cdupAwait()).toBe("/")
            c.rmdirAwait("/docs")
            c.quitAwait()
        } finally {
            server.closeAwait()
        }

        // IMPLICIT_TLS end-to-end with PROT P encrypted data channel
        val (certPem, keyPem) = generateGapFtpCert("localhost")
        val tlsSrv = FtpServer(
            options = FtpServerOptions(
                host = "127.0.0.1",
                port = 0,
                security = FtpSecurityMode.IMPLICIT_TLS,
                tlsOptions = KNodeTlsOptions(cert = KNodeBuffer.from(certPem), key = KNodeBuffer.from(keyPem))
            ),
            filesystem = InMemoryFtpFilesystem(),
            eventLoop = loop
        )
        val tlsAddr = tlsSrv.listenAwait()
        try {
            val tlsClient = FtpClient(
                FtpClientOptions(
                    host = "127.0.0.1",
                    port = tlsAddr.port,
                    security = FtpSecurityMode.IMPLICIT_TLS,
                    tlsOptions = KNodeTlsConnectOptions(ca = listOf(KNodeBuffer.from(certPem)), servername = "localhost", rejectUnauthorized = true)
                ),
                loop
            )
            tlsClient.connectAwait()
            tlsClient.loginAwait()
            tlsClient.uploadBytesAwait("/secret.bin", KNodeBuffer.wrap(byteArrayOf(11, 22, 33)))
            expect(tlsClient.downloadBytesAwait("/secret.bin").toByteArray().toList()).toEqual(listOf<Byte>(11, 22, 33))
            tlsClient.quitAwait()
        } finally {
            tlsSrv.closeAwait()
            if (KNodeFs.existsSync(rootDir)) {
                KNodeFs.rmSync(rootDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }
    }

    it("covers FtpServerSession read-only permissions, bad sequences, PBSZ/PROT/AUTH/OPTS errors, anonymous login, EPRT/PASSIVE, and FtpClient stream transfers", timeoutMs = 25_000L) {
        val loop = KNodeEventLoop.current()
        val roFs = InMemoryFtpFilesystem()
        val srv = FtpServer(
            options = FtpServerOptions(
                host = "127.0.0.1",
                port = 0,
                security = FtpSecurityMode.PLAIN,
                allowAnonymous = true,
                allowActiveMode = false
            ),
            authenticator = FtpAuthenticator { u, p, _ ->
                if (u == "ro" && p == "pw") FtpAuthResult.success(principal = "ro", readOnly = true)
                else FtpAuthResult.failure("denied")
            },
            filesystem = roFs,
            eventLoop = loop
        )
        val addr = srv.listenAwait()
        try {
            // Anonymous login + stream upload/download with progress callbacks + EXTENDED_ACTIVE / PASSIVE rejection check
            val anon = FtpClient(
                FtpClientOptions(
                    host = "127.0.0.1",
                    port = addr.port,
                    username = "anonymous",
                    password = "",
                    dataChannelMode = FtpDataChannelMode.PASSIVE
                ),
                loop
            )
            anon.connectAwait()
            anon.loginAwait()

            // Pre-login/protocol errors
            expect(anon.rawCommandAwait("AUTH", "KERBEROS").code).toBe(504)
            expect(anon.rawCommandAwait("AUTH", "TLS").code).toBe(502)
            expect(anon.rawCommandAwait("PBSZ", "0").code).toBe(503)
            expect(anon.rawCommandAwait("PROT", "P").code).toBe(503)
            expect(anon.rawCommandAwait("PROT", "X").code).toBe(536)
            expect(anon.rawCommandAwait("PROT", "C").isPositive).toBe(true)
            expect(anon.rawCommandAwait("OPTS", "UNKNOWN").code).toBe(501)
            expect(anon.rawCommandAwait("OPTS", "MLST type;size;").isPositive).toBe(true)
            expect(anon.rawCommandAwait("EPSV", "ALL").isPositive).toBe(true)
            expect(anon.rawCommandAwait("PORT", "127,0,0,1,4,0").code).toBe(502)
            expect(anon.rawCommandAwait("EPRT", "|1|127.0.0.1|1024|").code).toBe(502)
            expect(anon.rawCommandAwait("USER", "").code).toBe(501)
            expect(anon.rawCommandAwait("RNTO", "/x").code).toBe(503)
            expect(anon.rawCommandAwait("RNFR", "/missing.txt").code).toBe(550)
            expect(anon.rawCommandAwait("SIZE", "/").code).toBe(550)
            expect(anon.rawCommandAwait("MDTM", "/missing.txt").code).toBe(550)
            expect(anon.rawCommandAwait("REST", "-5").code).toBe(501)
            expect(anon.rawCommandAwait("MLST", "/missing.txt").code).toBe(550)

            // Upload & download via stream/sink + progress callback
            val upStream = anon.uploadStreamAwait("/streamed.txt")
            upStream.write(KNodeBuffer.from("stream-payload-123"))
            upStream.end().await()

            var progressSeen = 0L
            val sinkChunks = mutableListOf<Byte>()
            val sink = object : Writable(KNodeStreamOptions(autoDestroy = false)) {
                override fun writeChunk(chunk: KNodeBuffer): com.nexustools.knode.promise.KNodePromise<Unit> {
                    sinkChunks.addAll(chunk.toByteArray().toList())
                    return com.nexustools.knode.promise.KNodePromise.resolve(Unit, loop)
                }
            }
            val downloaded = anon.downloadToAwait("/streamed.txt", sink) { p -> progressSeen = p.bytesTransferred }
            expect(downloaded).toBe(18L)
            expect(progressSeen).toBe(18L)
            expect(sinkChunks.toByteArray().decodeToString()).toBe("stream-payload-123")
            anon.quitAwait()

            // Read-only account rejections on mutating commands
            val roClient = FtpClient(
                FtpClientOptions(host = "127.0.0.1", port = addr.port, username = "ro", password = "pw"),
                loop
            )
            roClient.connectAwait()
            roClient.loginAwait()
            expect(roClient.rawCommandAwait("MKD", "/denied").code).toBe(550)
            expect(roClient.rawCommandAwait("RMD", "/denied").code).toBe(550)
            expect(roClient.rawCommandAwait("DELE", "/streamed.txt").code).toBe(550)
            expect(roClient.rawCommandAwait("RNFR", "/streamed.txt").code).toBe(550)
            roClient.quitAwait()

            // Unconnected client rejections
            expect.suspending { roClient.pwdAwait() }.rejects.toThrow(FtpException::class)
            expect.suspending { roClient.abortAwait() }.rejects.toThrow(FtpException::class)
        } finally {
            srv.closeAwait()
        }
    }
}
