package com.nexustools.knode.ipc

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.codecs.ByteBuffer
import com.nexustools.knode.codecs.ByteOrder
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

@JestSuite
val jvmIpcEdgeAndLoopbackSuite = jestSuite("JvmIpcEdgeAndLoopback") {
    describe("IpcSharedMemoryRing and JvmSharedMemoryRegion boundaries and errors") {
        it("enforces full/empty boundaries, wraparound buffers, oversize errors, and closed-region checks") {
            val shmName = "jvm-shm-edge-${System.nanoTime()}-${Random.nextInt(1000, 9999)}"
            val producer = IpcSharedMemoryRing.create(shmName, capacityBytes = 64, unlinkOnClose = true)
            val consumer = IpcSharedMemoryRing.open(shmName, capacityBytes = 64)
            try {
                expect(producer.name).toBe(shmName)
                expect(producer.capacity).toBe(64)
                expect(producer.isClosed).toBe(false)
                expect(producer.descriptorHandle).toBeNull()
                expect(producer.availableToRead).toBe(0)
                expect(producer.availableToWrite).toBe(64)

                // Empty payload returns false; oversize frame throws EMSGSIZE
                expect(producer.tryWriteFrame(ByteArray(0))).toBe(false)
                expect { producer.tryWriteFrame(ByteArray(61)) }.toThrow(IpcException::class)

                // Fill ring to 64 bytes (2 frames of 4 + 28 = 32 bytes each)
                val f1 = ByteArray(28) { (it + 1).toByte() }
                val f2 = ByteArray(28) { (it + 101).toByte() }
                expect(producer.tryWriteFrame(f1)).toBe(true)
                expect(producer.availableToRead).toBe(32)
                expect(producer.availableToWrite).toBe(32)
                expect(producer.tryWriteFrame(f2)).toBe(true)
                expect(producer.availableToWrite).toBe(0)

                // Full ring rejects additional writes
                expect(producer.tryWriteFrame(byteArrayOf(1))).toBe(false)

                // Read first frame, then write across wrap-around boundary using KNodeBuffer & ByteBuffer
                expect(consumer.tryReadFrame()).toEqual(f1)
                expect(producer.availableToWrite).toBe(32)

                val f3 = ByteArray(20) { (it * 3).toByte() }
                expect(producer.tryWriteBuffer(KNodeBuffer.from(f3))).toBe(true)
                expect(consumer.tryReadBuffer()?.toByteArray()).toEqual(f2)
                expect(consumer.tryReadByteBuffer(ByteOrder.LITTLE_ENDIAN)?.toByteArray()).toEqual(f3)
                expect(consumer.tryReadFrame()).toBeNull()

                val f4 = ByteArray(40) { (it + 7).toByte() }
                expect(producer.tryWriteByteBuffer(ByteBuffer.wrap(f4))).toBe(true)
                expect(consumer.tryReadFrame()).toEqual(f4)
            } finally {
                consumer.close()
                consumer.close() // idempotent
                producer.close()
            }
            expect(producer.isClosed).toBe(true)
            expect(producer.availableToRead).toBe(0)
            expect(producer.availableToWrite).toBe(0)
            expect(producer.tryWriteFrame(byteArrayOf(1))).toBe(false)
            expect(consumer.tryReadFrame()).toBeNull()

            // Validation & error paths
            expect { IpcSharedMemoryRing.create("", 64) }.toThrow(IllegalArgumentException::class)
            expect { IpcSharedMemoryRing.create("too-small", 32) }.toThrow(IllegalArgumentException::class)
            expect { IpcSharedMemoryRing.open("missing-shm-${System.nanoTime()}", 64) }.toThrow(IpcException::class)
            expect {
                IpcSharedMemoryRing.openDescriptor(IpcDescriptorHandle(1L, ownsHandle = false), 64)
            }.toThrow(KNodeUnsupportedCapabilityException::class)
        }

        it("supports JvmSharedMemoryRegion volatile reads/writes and fails on closed region") {
            val name = "jvm-shm-raw-${System.nanoTime()}-${Random.nextInt(1000, 9999)}"
            val region = PlatformIpcSharedMemoryDriver.create(name, 128)
            try {
                region.writeInt32Volatile(0, 0x12345678)
                region.writeInt64Volatile(8, -9876543210123L)
                region.memoryBarrier()
                expect(region.readInt32Volatile(0)).toBe(0x12345678)
                expect(region.readInt64Volatile(8)).toBe(-9876543210123L)

                val src = byteArrayOf(11, 22, 33, 44)
                region.writeBytes(16, src, 0, src.size)
                val dst = ByteArray(4)
                region.readBytes(16, dst, 0, dst.size)
                expect(dst).toEqual(src)
                region.readBytes(16, dst, 0, 0) // zero-length no-op
            } finally {
                region.close(unlinkOnClose = true)
            }
            expect(region.isClosed).toBe(true)
            expect { region.readInt32Volatile(0) }.toThrow(IllegalStateException::class)
            expect { region.writeInt32Volatile(0, 1) }.toThrow(IllegalStateException::class)
            expect { region.readInt64Volatile(0) }.toThrow(IllegalStateException::class)
            expect { region.writeInt64Volatile(0, 1L) }.toThrow(IllegalStateException::class)
            expect { region.readBytes(0, ByteArray(4), 0, 4) }.toThrow(IllegalStateException::class)
            expect { region.writeBytes(0, ByteArray(4), 0, 4) }.toThrow(IllegalStateException::class)
        }
    }

    describe("JVM AF_UNIX and Win32 Named Pipe loopback + error paths") {
        it("rejects duplicate server on active AF_UNIX socket, cleans stale socket, and supports Duplex stream", timeoutMs = 30_000L) {
            val baseDir = Files.createTempDirectory("knode-unix-edge").toFile()
            try {
                val server1 = PlatformIpcServerDriver()
                val duplexReceived = CompletableDeferred<ByteArray>()
                expect(
                    server1.startWithTransport(
                        transportKind = IpcChannelAddress.TRANSPORT_UNIX_SOCKET,
                        channelName = "edge-sock",
                        runtimeDir = baseDir.absolutePath
                    ) { conn ->
                        try {
                            val body = conn.readBody(timeoutMs = 3_000)
                            if (body != null) {
                                duplexReceived.complete(body)
                                conn.sendBody(body.reversedArray())
                            }
                        } finally {
                            conn.close()
                        }
                    }
                ).toBe(true)

                val addr = server1.address!!
                expect(server1.isRunning).toBe(true)
                // Active socket must prevent a second server from stealing it
                val serverDup = PlatformIpcServerDriver()
                expect(
                    serverDup.startWithTransport(
                        transportKind = IpcChannelAddress.TRANSPORT_UNIX_SOCKET,
                        channelName = "edge-sock",
                        runtimeDir = baseDir.absolutePath
                    ) {}
                ).toBe(false)

                val loop = KNodeEventLoop()
                var replyBytes: ByteArray? = null
                loop.withCurrent {
                    val client = IpcClient.connect(addr, timeoutMs = 3_000)
                    expect(client).toBeNotNull()
                    val duplex = client!!.asDuplexStream()
                    duplex.onData { buf ->
                        if (replyBytes == null) {
                            replyBytes = buf.toByteArray()
                            duplex.end()
                        }
                    }
                    duplex.write(KNodeBuffer.from(byteArrayOf(1, 2, 3, 4, 5)))
                }
                loop.run()

                expect(withTimeout(3_000L) { duplexReceived.await() }).toEqual(byteArrayOf(1, 2, 3, 4, 5))
                expect(replyBytes).toEqual(byteArrayOf(5, 4, 3, 2, 1))
                server1.close()

                // Stale file at socket path is cleaned up automatically on new start
                val staleFile = File(addr.endpointAddress)
                staleFile.parentFile?.mkdirs()
                staleFile.writeText("stale")
                val server2 = PlatformIpcServerDriver()
                expect(
                    server2.startWithTransport(
                        transportKind = IpcChannelAddress.TRANSPORT_UNIX_SOCKET,
                        channelName = "edge-sock",
                        runtimeDir = baseDir.absolutePath
                    ) {}
                ).toBe(true)
                server2.close()

                expect(JvmUnixDomainSocketBridge.connect("", 100, IpcConfig())).toBeNull()
            } finally {
                baseDir.deleteRecursively()
            }
        }

        it("exercises Win32 Named Pipe loopback on Windows or verifies KNodeUnsupportedCapabilityException off-Windows", timeoutMs = 30_000L) {
            val isWindows = System.getProperty("os.name").orEmpty().lowercase().contains("win")
            if (isWindows && JvmWindowsNamedPipeBridge.isSupported()) {
                val pipeServer = PlatformIpcServerDriver()
                val gotPacket = CompletableDeferred<IpcPacket>()
                val pipeChannel = "win-pipe-loop-${System.nanoTime()}-${Random.nextInt(1000, 9999)}"
                expect(
                    pipeServer.startWithTransport(
                        transportKind = IpcChannelAddress.TRANSPORT_WINDOWS_NAMED_PIPE,
                        channelName = pipeChannel,
                        runtimeDir = ""
                    ) { conn ->
                        try {
                            val req = conn.receivePacket(timeoutMs = 4_000)
                            if (req != null) {
                                gotPacket.complete(req)
                                conn.sendPacket(
                                    IpcPacket(
                                        id = 2L,
                                        type = "pipe-ack",
                                        replyToId = req.id,
                                        payload = req.payload
                                    )
                                )
                            }
                        } finally {
                            conn.close()
                        }
                    }
                ).toBe(true)

                val addr = pipeServer.address!!
                expect(addr.transportKind).toBe(IpcChannelAddress.TRANSPORT_WINDOWS_NAMED_PIPE)
                try {
                    val client = IpcClient.connectAsync(addr, timeoutMs = 4_000)
                    expect(client).toBeNotNull()
                    val req = IpcPacket(id = 77L, type = "ping", payload = BinaryValue.ofString("win32"))
                    val reply = client!!.requestPacketAsync(req, timeoutMs = 4_000)
                    expect(withTimeout(4_000L) { gotPacket.await() }).toEqual(req)
                    expect(reply?.replyToId).toBe(77L)
                    expect(reply?.payload?.asString()).toBe("win32")
                    client.closeAsync()

                    // Fallback RandomAccessFile client against live Win32 Named Pipe server
                    val fallbackClient = JvmFallbackNamedPipeClientConnection.connect(
                        addr.endpointAddress,
                        timeoutMs = 4_000,
                        config = IpcConfig()
                    )
                    expect(fallbackClient).toBeNotNull()
                    expect(fallbackClient!!.sendPacket(IpcPacket(id = 88L, type = "fallback"))).toBe(true)
                    val fallbackAck = fallbackClient.receivePacket(timeoutMs = 4_000)
                    expect(fallbackAck?.replyToId).toBe(88L)
                    fallbackClient.close()
                } finally {
                    pipeServer.closePromise().await()
                }

                expect(JvmWindowsNamedPipeBridge.connect("", 100, IpcConfig())).toBeNull()
                expect(
                    JvmWindowsNamedPipeBridge.connect(
                        "\\\\.\\pipe\\knode-missing-${System.nanoTime()}",
                        timeoutMs = 50,
                        config = IpcConfig()
                    )
                ).toBeNull()
            } else {
                expect { JvmWindowsNamedPipeBridge.openSharedArena() }
                    .toThrow(KNodeUnsupportedCapabilityException::class)
                expect {
                    JvmFallbackNamedPipeClientConnection.connect("\\\\.\\pipe\\knode-unsupported", 50, IpcConfig())
                }.toThrow(KNodeUnsupportedCapabilityException::class)
            }
        }
    }
}
