package com.nexustools.knode.ipc

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import kotlin.random.Random

@JestSuite
val jvmIpcCoverageGapSuite = jestSuite("JvmIpcCoverageGap") {
    describe("IpcServer public API, multi-client, timeouts, and disconnect paths") {
        it("binds IpcServer via bindAsync/start, handles large >65KB frames, timeouts, and disconnects on AF_UNIX", timeoutMs = 30_000L) {
            val baseDir = Files.createTempDirectory("knode-ipc-gap-unix").toFile()
            try {
                val driver = PlatformIpcServerDriver()
                val acceptedCount = CompletableDeferred<Unit>()
                var seen = 0
                expect(
                    driver.startWithTransport(
                        transportKind = IpcChannelAddress.TRANSPORT_UNIX_SOCKET,
                        channelName = "gap-unix",
                        runtimeDir = baseDir.absolutePath
                    ) { conn ->
                        try {
                            seen++
                            if (seen >= 2 && !acceptedCount.isCompleted) acceptedCount.complete(Unit)
                            val pkt = conn.receivePacket(timeoutMs = 3_000)
                            if (pkt != null) {
                                conn.sendPacket(
                                    IpcPacket(
                                        id = pkt.id + 100L,
                                        type = "echo-big",
                                        replyToId = pkt.id,
                                        payload = pkt.payload
                                    )
                                )
                            }
                        } finally {
                            conn.close()
                        }
                    }
                ).toBe(true)

                val addr = driver.address!!
                // Client 1: large >160 KB payload exercising multi-chunk writeFrameBytes + timeoutMs=0/short timeout
                val c1 = IpcClient.connectAsync(addr, timeoutMs = 3_000)!!
                expect(c1.receivePacket(timeoutMs = 0)).toBeNull()
                expect(c1.receivePacket(timeoutMs = 20)).toBeNull()
                val bigBytes = ByteArray(180_000) { ((it * 19 + 5) and 0xFF).toByte() }
                val r1 = c1.requestPacketAsync(
                    IpcPacket(id = 1L, type = "big", payload = BinaryValue.ofBytes(bigBytes)),
                    timeoutMs = 5_000
                )
                expect(r1?.payload?.bytesOrNull()).toEqual(bigBytes)
                // Server closes connection after reply -> subsequent read returns null & write fails cleanly
                expect(c1.receivePacket(timeoutMs = 1_000)).toBeNull()
                expect(c1.sendPacket(IpcPacket(id = 99L, type = "after-eof"))).toBe(false)
                c1.closeAsync()

                // Client 2: verifies multiple sequential/concurrent connections
                val c2 = IpcClient.connect(addr, timeoutMs = 3_000)!!
                val r2 = c2.requestPacketAsync(IpcPacket(id = 2L, type = "ping"), timeoutMs = 3_000)
                expect(r2?.replyToId).toBe(2L)
                withTimeout(3_000L) { acceptedCount.await() }
                c2.close()

                driver.close()
            } finally {
                baseDir.deleteRecursively()
            }
        }

        it("exercises top-level IpcServer bindAsync/closeAsync and Windows Named Pipe edge branches", timeoutMs = 30_000L) {
            val baseDir = Files.createTempDirectory("knode-ipc-topserver").toFile()
            try {
                val server = IpcServer()
                val addr = server.bindAsync(
                    channelName = "top-srv-${System.nanoTime()}",
                    runtimeDir = baseDir.absolutePath
                ) { conn ->
                    try {
                        val pkt = conn.receivePacket(timeoutMs = 3_000)
                        if (pkt != null) {
                            conn.sendPacket(
                                IpcPacket(
                                    id = 99L,
                                    type = "top-ack",
                                    replyToId = pkt.id,
                                    payload = pkt.payload
                                )
                            )
                        }
                    } finally {
                        conn.close()
                    }
                }
                expect(server.isRunning).toBe(true)
                expect(server.address).toEqual(addr)

                val client = IpcClient.connectAsync(addr, timeoutMs = 3_000)!!
                val bigPayload = ByteArray(140_000) { (it and 0xFF).toByte() }
                val reply = client.requestPacketAsync(
                    IpcPacket(id = 55L, type = "top-big", payload = BinaryValue.ofBytes(bigPayload)),
                    timeoutMs = 5_000
                )
                expect(reply?.payload?.bytesOrNull()).toEqual(bigPayload)
                client.closeAsync()
                server.closeAsync()
                expect(server.isRunning).toBe(false)
            } finally {
                baseDir.deleteRecursively()
            }

            if (System.getProperty("os.name").orEmpty().lowercase().contains("win") &&
                JvmWindowsNamedPipeBridge.isSupported()
            ) {
                // Duplicate Win32 pipe server on same first-instance pipe fails, blank name fails
                val pipeServer = JvmWin32NamedPipeServer()
                expect(pipeServer.start("", IpcConfig()) {}).toBe(false)
                val pipeAddr = IpcChannelAddress.resolveDesktopEndpoint(
                    channelName = "win-gap-${System.nanoTime()}",
                    osHint = "windows"
                )
                expect(
                    pipeServer.start(pipeAddr.endpointAddress, IpcConfig()) { conn ->
                        try {
                            val req = conn.receivePacket(timeoutMs = 3_000)
                            if (req != null) {
                                conn.sendPacket(IpcPacket(id = 2L, type = "ack", replyToId = req.id, payload = req.payload))
                            }
                        } finally {
                            conn.close()
                        }
                    }
                ).toBe(true)
                val dupPipeServer = JvmWin32NamedPipeServer()
                expect(dupPipeServer.start(pipeAddr.endpointAddress, IpcConfig()) {}).toBe(false)

                try {
                    val client = IpcClient.connect(pipeAddr, timeoutMs = 3_000)!!
                    // Non-blocking / timeout read branches on JvmWin32NamedPipeConnection
                    expect(client.receivePacket(timeoutMs = 0)).toBeNull()
                    expect(client.receivePacket(timeoutMs = 20)).toBeNull()
                    val large = ByteArray(150_000) { ((it * 7) and 0xFF).toByte() }
                    val reply = client.requestPacketAsync(
                        IpcPacket(id = 11L, type = "pipe-big", payload = BinaryValue.ofBytes(large)),
                        timeoutMs = 5_000
                    )
                    expect(reply?.payload?.bytesOrNull()).toEqual(large)
                    expect(client.receivePacket(timeoutMs = 1_000)).toBeNull()
                    client.close()

                    // Fallback client disconnect/error & missing pipe
                    val fb = JvmFallbackNamedPipeClientConnection.connect(pipeAddr.endpointAddress, 3_000, IpcConfig())!!
                    expect(fb.sendPacket(IpcPacket(id = 12L, type = "fb-big", payload = BinaryValue.ofBytes(large)))).toBe(true)
                    expect(fb.receivePacket(timeoutMs = 3_000)?.replyToId).toBe(12L)
                    expect(fb.receivePacket(timeoutMs = 500)).toBeNull()
                    fb.close()
                    expect(JvmFallbackNamedPipeClientConnection.connect("", 50, IpcConfig())).toBeNull()
                    expect(
                        JvmFallbackNamedPipeClientConnection.connect("\\\\.\\pipe\\missing-${System.nanoTime()}", 50, IpcConfig())
                    ).toBeNull()
                } finally {
                    pipeServer.close()
                    pipeServer.close() // idempotent
                }

                // Win32 handle duplication & closing via IpcDescriptorHandle + JvmWindowsNamedPipeBridge
                val evHandle = JvmWindowsNamedPipeBridge.createManualResetEvent()!!
                val arena = JvmWindowsNamedPipeBridge.openSharedArena()
                val segClass = Class.forName("java.lang.foreign.MemorySegment")
                val rawAddr = segClass.getMethod("address").invoke(evHandle) as Long
                val desc = IpcDescriptorHandle(rawAddr, IpcDescriptorHandle.Kind.WIN32_HANDLE, ownsHandle = true)
                val dupDesc = desc.duplicate()
                expect(dupDesc.isValid).toBe(true)
                dupDesc.close()
                JvmWindowsNamedPipeBridge.setEvent(evHandle)
                JvmWindowsNamedPipeBridge.resetEvent(evHandle)
                JvmWindowsNamedPipeBridge.closeArena(arena)
                desc.close()
                expect { JvmWindowsNamedPipeBridge.duplicateHandleInCurrentProcess(-1L) }.toThrow(IpcException::class)
            } else {
                expect {
                    PlatformDescriptorHandleSupport.duplicateLocal(IpcDescriptorHandle.Kind.POSIX_FD, 1L)
                }.toThrow(KNodeUnsupportedCapabilityException::class)
            }
        }
    }

    describe("IpcSharedMemoryRing corrupt header and frame guards") {
        it("rejects corrupt KSHM header and invalid ring frame lengths") {
            val badName = "jvm-shm-badhdr-${System.nanoTime()}-${Random.nextInt(1000, 9999)}"
            val rawRegion = PlatformIpcSharedMemoryDriver.create(badName, 128)
            try {
                rawRegion.writeInt32Volatile(0, 0x11223344) // invalid magic
                expect { IpcSharedMemoryRing.open(badName, 64) }.toThrow(IpcException::class)
            } finally {
                rawRegion.close(unlinkOnClose = true)
            }

            // Corrupt frame length inside valid ring triggers tryReadFrame() == null
            val ringName = "jvm-shm-badframe-${System.nanoTime()}-${Random.nextInt(1000, 9999)}"
            val ring = IpcSharedMemoryRing.create(ringName, capacityBytes = 64, unlinkOnClose = true)
            val spyRegion = PlatformIpcSharedMemoryDriver.open(ringName, IpcSharedMemoryRing.HEADER_SIZE_BYTES + 64)
            try {
                // Write fake header (writeOffset=8, readOffset=0) with invalid frame len=999
                spyRegion.writeInt32Volatile(IpcSharedMemoryRing.HEADER_SIZE_BYTES, 999)
                spyRegion.writeInt64Volatile(16, 8L)
                spyRegion.memoryBarrier()
                expect(ring.tryReadFrame()).toBeNull()
            } finally {
                spyRegion.close(unlinkOnClose = false)
                ring.close()
            }
        }
    }
}
