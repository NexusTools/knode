package com.nexustools.knode.ipc

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.dsl.expect
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

@JestSuite
val jvmIpcTransportSuite = jestSuite("JvmIpcTransport") {
    describe("JVM AF_UNIX and Win32 Named Pipe transports and shared memory") {
        it("supports AF_UNIX server/client, long path shortening, large payloads, and async promises") {
            val baseDir = Files.createTempDirectory("knode-jvm-unix").toFile()
            try {
                val longRuntimeDir = File(
                    baseDir,
                    "alpha-0123456789/beta-0123456789/gamma-0123456789/delta-0123456789/epsilon-0123456789/runtime"
                )
                expect(longRuntimeDir.mkdirs()).toBe(true)
                expect(longRuntimeDir.absolutePath.toByteArray(Charsets.UTF_8).size).toBeGreaterThan(120)

                val driver = PlatformIpcServerDriver()
                val receivedPayload = CompletableDeferred<ByteArray>()
                expect(
                    driver.startWithTransport(
                        transportKind = IpcChannelAddress.TRANSPORT_UNIX_SOCKET,
                        channelName = "jvm-unix-long",
                        runtimeDir = longRuntimeDir.absolutePath
                    ) { conn ->
                        try {
                            val req = conn.receivePacket(timeoutMs = 4_000)
                            if (req != null) {
                                req.payload.bytesOrNull()?.let { bytes ->
                                    if (!receivedPayload.isCompleted) {
                                        receivedPayload.complete(bytes)
                                    }
                                }
                                conn.sendPacket(
                                    IpcPacket(
                                        id = req.id + 1L,
                                        type = "unix-ack",
                                        payload = req.payload,
                                        replyToId = req.id
                                    )
                                )
                            }
                        } finally {
                            conn.close()
                        }
                    }
                ).toBe(true)

                val addr = driver.address
                expect(addr).toBeNotNull()
                expect(addr!!.transportKind).toBe(IpcChannelAddress.TRANSPORT_UNIX_SOCKET)
                expect(addr.endpointAddress.toByteArray(Charsets.UTF_8).size).toBeLessThanOrEqual(96)
                val sockFile = File(addr.endpointAddress)
                expect(sockFile.exists()).toBe(true)

                try {
                    val client = IpcClient.connectAsync(addr, timeoutMs = 4_000)
                    expect(client).toBeNotNull()
                    try {
                        val payload = ByteArray(1_100_000) { ((it * 13) and 0xFF).toByte() }
                        val reply = client!!.requestPacketAsync(
                            IpcPacket(
                                id = 7L,
                                type = "blob",
                                payload = BinaryValue.ofBytes(payload)
                            ),
                            timeoutMs = 5_000
                        )
                        val serverGot = withTimeout(5_000L) { receivedPayload.await() }
                        expect(serverGot).toEqual(payload)
                        expect(reply).toBeNotNull()
                        expect(reply!!.replyToId).toBe(7L)
                        expect(reply.payload.bytesOrNull()).toEqual(payload)
                    } finally {
                        client?.closeAsync()
                    }
                } finally {
                    driver.closePromise().await()
                }
                expect(sockFile.exists()).toBe(false)
                expect(IpcClient.connect(addr, timeoutMs = 200)).toBeNull()
            } finally {
                baseDir.deleteRecursively()
            }
        }

        it("supports lock-free IpcSharedMemoryRing wraparound round-trips") {
            val shmName = "jvm-shm-ring-${System.nanoTime()}-${Random.nextInt(1000, 9999)}"
            val producer = IpcSharedMemoryRing.create(shmName, capacityBytes = 512, unlinkOnClose = true)
            val consumer = IpcSharedMemoryRing.open(shmName, capacityBytes = 512)
            try {
                for (i in 1..20) {
                    val pkt = IpcPacket(
                        id = i.toLong(),
                        type = "shm-msg",
                        payload = BinaryValue.ofBytes(ByteArray(128) { (i + it).toByte() })
                    )
                    expect(producer.tryWritePacket(pkt)).toBe(true)
                    val got = consumer.tryReadPacket()
                    expect(got).toEqual(pkt)
                }
                expect(consumer.tryReadPacket()).toBeNull()
            } finally {
                consumer.close()
                producer.close()
            }
        }
    }
}
