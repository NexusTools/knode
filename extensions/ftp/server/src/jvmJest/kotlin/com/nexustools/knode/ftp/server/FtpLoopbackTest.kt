package com.nexustools.knode.ftp.server

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.ftp.client.FtpClient
import com.nexustools.knode.ftp.client.FtpClientOptions
import com.nexustools.knode.ftp.common.FtpDataChannelMode
import com.nexustools.knode.ftp.common.FtpException
import com.nexustools.knode.ftp.common.FtpFileType
import com.nexustools.knode.ftp.common.FtpSecurityMode
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.coroutineScope
import java.nio.file.Files

private suspend fun runFtpLoop(block: suspend (KNodeEventLoop) -> Unit) {
    block(KNodeEventLoop.current())
}

private suspend fun generateFtpTestCert(commonName: String = "localhost"): Pair<String, String> {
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
    val serial = tlv(0x02, byteArrayOf(0x01, 0x44, 0x55, 0x66))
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
val ftpLoopbackSuite: JestSuiteNode = jestSuite("FtpLoopback") {
    describe("Live FTP client <-> server transfers, REST resume, and directory operations") {
        it("uploads, downloads, resumes with REST, appends, lists MLSD/LIST, renames, and deletes") {
            runFtpLoop { loop ->
                val fs = InMemoryFtpFilesystem(loop)
                val server = FtpServer(
                    options = FtpServerOptions(host = "127.0.0.1", port = 0),
                    authenticator = FtpAuthenticator { user, pass, _ ->
                        if (user == "alice" && pass == "s3cr3t") FtpAuthResult.success(user)
                        else FtpAuthResult.failure()
                    },
                    filesystem = fs,
                    eventLoop = loop
                )
                val addr = server.listenAwait()
                try {
                    val client = FtpClient(
                        options = FtpClientOptions(
                            host = "127.0.0.1",
                            port = addr.port,
                            username = "alice",
                            password = "s3cr3t",
                            dataChannelMode = FtpDataChannelMode.EXTENDED_PASSIVE
                        ),
                        eventLoop = loop
                    )
                    client.connectAwait()
                    expect(client.pwdAwait()).toBe("/")

                    client.mkdirAwait("/uploads")
                    client.cdAwait("/uploads")
                    expect(client.pwdAwait()).toBe("/uploads")

                    val payload = ByteArray(16_384) { idx -> ((idx * 17 + 3) and 0xFF).toByte() }
                    val uploaded = client.uploadBytesAwait("blob.bin", KNodeBuffer.wrap(payload))
                    expect(uploaded).toBe(16_384L)
                    expect(client.sizeAwait("/uploads/blob.bin")).toBe(16_384L)

                    val mlsdEntries = client.mlsdAwait("/uploads")
                    expect(mlsdEntries.any { it.name == "blob.bin" && it.size == 16_384L && it.type == FtpFileType.FILE }).toBeTruthy()
                    val mlstEntry = client.mlstAwait("/uploads/blob.bin")
                    expect(mlstEntry?.size).toBe(16_384L)

                    val fullDownload = client.downloadBytesAwait("/uploads/blob.bin").toByteArray()
                    expect(fullDownload.contentEquals(payload)).toBeTruthy()

                    // REST partial resume starting at byte 4096
                    val resumed = client.downloadBytesAwait("/uploads/blob.bin", startOffset = 4096L).toByteArray()
                    expect(resumed.size).toBe(12_288)
                    expect(resumed.contentEquals(payload.copyOfRange(4096, payload.size))).toBeTruthy()

                    // APPE append
                    val suffix = "END-TAIL".encodeToByteArray()
                    client.uploadBytesAwait("/uploads/blob.bin", KNodeBuffer.wrap(suffix), append = true)
                    expect(client.sizeAwait("/uploads/blob.bin")).toBe(16_384L + suffix.size)

                    // RNFR/RNTO + DELE + CDUP + RMD
                    client.renameAwait("blob.bin", "moved.bin")
                    expect(client.listAwait("/uploads").map { it.name }).toContain("moved.bin")
                    client.deleteAwait("moved.bin")
                    client.cdupAwait()
                    client.rmdirAwait("/uploads")
                    client.quitAwait()
                } finally {
                    server.closeAwait()
                }
            }
        }

        it("upgrades control and data channels using Explicit AUTH TLS + PBSZ 0 + PROT P") {
            runFtpLoop { loop ->
                val (certPem, keyPem) = generateFtpTestCert("localhost")
                val fs = InMemoryFtpFilesystem(loop)
                val server = FtpServer(
                    options = FtpServerOptions(
                        host = "127.0.0.1",
                        port = 0,
                        security = FtpSecurityMode.EXPLICIT_TLS_REQUIRED,
                        tlsOptions = KNodeTlsOptions(
                            cert = KNodeBuffer.from(certPem),
                            key = KNodeBuffer.from(keyPem)
                        )
                    ),
                    authenticator = FtpAuthenticator { user, pass, _ ->
                        if (user == "ftps" && pass == "tlspass") FtpAuthResult.success(user)
                        else FtpAuthResult.failure()
                    },
                    filesystem = fs,
                    eventLoop = loop
                )
                val addr = server.listenAwait()
                try {
                    val client = FtpClient(
                        options = FtpClientOptions(
                            host = "127.0.0.1",
                            port = addr.port,
                            username = "ftps",
                            password = "tlspass",
                            security = FtpSecurityMode.EXPLICIT_TLS_REQUIRED,
                            tlsOptions = KNodeTlsConnectOptions(
                                ca = listOf(KNodeBuffer.from(certPem)),
                                servername = "localhost",
                                rejectUnauthorized = true
                            ),
                            dataChannelMode = FtpDataChannelMode.PASSIVE
                        ),
                        eventLoop = loop
                    )
                    client.connectAwait()
                    expect(client.isTlsActive).toBeTruthy()
                    expect(client.isDataProtected).toBeTruthy()

                    val secretData = "Encrypted-FTPS-Channel-Payload-0123456789".encodeToByteArray()
                    client.uploadBytesAwait("/secret.txt", KNodeBuffer.wrap(secretData))
                    val fetched = client.downloadBytesAwait("/secret.txt").toByteArray()
                    expect(fetched.decodeToString()).toBe(secretData.decodeToString())
                    client.quitAwait()
                } finally {
                    server.closeAwait()
                }
            }
        }
    }

    describe("LocalKNodeFtpFilesystem chroot sandbox") {
        it("confines path resolution strictly inside the configured root directory and supports full CRUD") {
            val tmpRoot = Files.createTempDirectory("knode-ftp-chroot-").toFile()
            try {
                runFtpLoop { loop ->
                    val localFs = LocalKNodeFtpFilesystem(tmpRoot.absolutePath)
                    expect(localFs.mkdir("/sub")).toBe(true)
                    expect(localFs.mkdir("/sub")).toBe(false)
                    expect(localFs.stat("/missing.txt")).toBeNull()

                    val w = localFs.openWrite("/sub/data.txt", 0L, append = false)
                    w.write(KNodeBuffer.from("ABC"))
                    w.end().await()
                    val app = localFs.openWrite("/sub/data.txt", 0L, append = true)
                    app.write(KNodeBuffer.from("DEF"))
                    app.end().await()
                    val patch = localFs.openWrite("/sub/data.txt", 2L, append = false)
                    patch.write(KNodeBuffer.from("XY"))
                    patch.end().await()

                    val listed = localFs.list("/sub")
                    expect(listed.map { it.name }).toEqual(listOf("data.txt"))
                    expect(localFs.list("/sub/data.txt")).toHaveLength(1)

                    val rd = localFs.openRead("/sub/data.txt", offset = 2L)
                    expect(rd.readAll().await().toString(KNodeBufferEncoding.UTF8)).toBe("XYEF")

                    expect(localFs.rename("/sub/data.txt", "/sub/renamed.txt")).toBe(true)
                    expect(localFs.rename("/sub/missing.txt", "/sub/x.txt")).toBe(false)
                    expect(localFs.delete("/sub/renamed.txt")).toBe(true)
                    expect(localFs.delete("/sub/renamed.txt")).toBe(false)
                    expect(localFs.rmdir("/sub")).toBe(true)
                    expect(localFs.rmdir("/sub")).toBe(false)
                    expect.suspending { localFs.openRead("/nope", 0L) }.rejects.toThrow(FtpException::class)

                    val server = FtpServer(
                        options = FtpServerOptions(host = "127.0.0.1", port = 0),
                        filesystem = localFs,
                        eventLoop = loop
                    )
                    val addr = server.listenAwait()
                    try {
                        val client = FtpClient(
                            options = FtpClientOptions(host = "127.0.0.1", port = addr.port),
                            eventLoop = loop
                        )
                        client.connectAwait()
                        client.uploadBytesAwait("/../../escaped.txt", KNodeBuffer.from("sandboxed"))
                        val hostTarget = java.io.File(tmpRoot, "escaped.txt")
                        expect(hostTarget.exists()).toBeTruthy()
                        expect(hostTarget.readText()).toBe("sandboxed")
                        expect(client.pwdAwait()).toBe("/")
                        client.quitAwait()
                    } finally {
                        server.closeAwait()
                    }
                }
            } finally {
                tmpRoot.deleteRecursively()
            }
        }
    }

    describe("IMPLICIT_TLS server and allowActiveMode=false enforcement") {
        it("handles IMPLICIT_TLS control + PROT P data and rejects PORT when allowActiveMode=false") {
            runFtpLoop { loop ->
                val (certPem, keyPem) = generateFtpTestCert("localhost")
                val fs = InMemoryFtpFilesystem(loop)
                val server = FtpServer(
                    options = FtpServerOptions(
                        host = "127.0.0.1",
                        port = 0,
                        security = FtpSecurityMode.IMPLICIT_TLS,
                        allowActiveMode = false,
                        tlsOptions = KNodeTlsOptions(
                            cert = KNodeBuffer.from(certPem),
                            key = KNodeBuffer.from(keyPem)
                        )
                    ),
                    filesystem = fs,
                    eventLoop = loop
                )
                val addr = server.listenAwait()
                try {
                    val client = FtpClient(
                        options = FtpClientOptions(
                            host = "127.0.0.1",
                            port = addr.port,
                            security = FtpSecurityMode.IMPLICIT_TLS,
                            tlsOptions = KNodeTlsConnectOptions(
                                ca = listOf(KNodeBuffer.from(certPem)),
                                servername = "localhost",
                                rejectUnauthorized = true
                            )
                        ),
                        eventLoop = loop
                    )
                    client.connectAwait()
                    expect(client.isTlsActive).toBe(true)
                    expect(client.isDataProtected).toBe(true)

                    // AUTH TLS when already active -> 503
                    expect(client.rawCommandAwait("AUTH", "TLS").code).toBe(503)
                    // PORT/EPRT when allowActiveMode=false -> 502
                    expect(client.rawCommandAwait("PORT", "127,0,0,1,19,136").code).toBe(502)
                    expect(client.rawCommandAwait("EPRT", "|1|127.0.0.1|5000|").code).toBe(502)

                    client.uploadBytesAwait("/imp.txt", KNodeBuffer.from("implicit-ok"))
                    expect(client.downloadBytesAwait("/imp.txt").toString(KNodeBufferEncoding.UTF8)).toBe("implicit-ok")
                    client.quitAwait()
                } finally {
                    server.closeAwait()
                }
            }
        }
    }
}
