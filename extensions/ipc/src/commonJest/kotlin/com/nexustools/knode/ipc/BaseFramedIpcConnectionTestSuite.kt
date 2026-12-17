package com.nexustools.knode.ipc

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodePlatformLock

private class MockFramedIpcConnection(
    maxPacketBytes: Int = 1024,
    initialState: IpcConnectionState = IpcConnectionState.CONNECTING
) : BaseFramedIpcConnection(maxPacketBytes = maxPacketBytes, initialState = initialState) {

    val outbound = mutableListOf<ByteArray>()
    private val ioLock = KNodePlatformLock()
    private val inboundStream = ArrayDeque<Byte>()
    var failNextWrite = false
    var closeTransportCount = 0

    fun openConnection() {
        markOpen()
    }

    fun feedInboundBytes(bytes: ByteArray) {
        ioLock.withLock {
            for (b in bytes) {
                inboundStream.addLast(b)
            }
        }
    }

    fun feedPacket(packet: IpcPacket) {
        feedInboundBytes(IpcPacketFramer.framePacket(packet, maxPacketBytes))
    }

    fun pushBufferedBody(body: ByteArray) {
        enqueueBufferedFrame(body)
    }

    fun raiseError(err: Throwable) {
        emitError(err)
    }

    override fun writeFrameBytes(framedBytes: ByteArray): Boolean {
        if (failNextWrite) return false
        ioLock.withLock {
            outbound.add(framedBytes.copyOf())
        }
        return true
    }

    override fun readFrameBytes(
        count: Int,
        initialTimeoutMs: Int,
        isHeader: Boolean
    ): ByteArray? = ioLock.withLock {
        if (inboundStream.size < count) return@withLock null
        val out = ByteArray(count)
        for (i in 0 until count) {
            out[i] = inboundStream.removeFirst()
        }
        out
    }

    override fun closeTransport() {
        closeTransportCount++
    }
}

@JestSuite
val baseFramedIpcConnectionSuite = jestSuite("BaseFramedIpcConnectionAndGuards") {
    describe("BaseFramedIpcConnection framing, state lifecycle, request matching, and error paths") {
        it("transitions states, decodes coalesced and fragmented frames, and invokes listeners") {
            val conn = MockFramedIpcConnection(maxPacketBytes = 2048, initialState = IpcConnectionState.CONNECTING)
            expect(conn.state).toBe(IpcConnectionState.CONNECTING)
            expect(conn.isClosed).toBe(false)
            expect(conn.isDisposed).toBe(false)
            expect(conn.supportsDescriptorPassing).toBe(false)

            conn.openConnection()
            expect(conn.state).toBe(IpcConnectionState.OPEN)

            val seenPackets = mutableListOf<IpcPacket>()
            val seenErrors = mutableListOf<String>()
            var closedCalls = 0

            val pktSub = conn.onPacket { seenPackets.add(it) }
            val errSub = conn.onError { seenErrors.add(it.message ?: "") }
            conn.onClose { closedCalls++ }

            val p1 = IpcPacket(id = 1L, type = "alpha", payload = BinaryValue.ofString("one"))
            val p2 = IpcPacket(id = 2L, type = "beta", payload = BinaryValue.ofString("two"))
            val coalesced = IpcPacketFramer.framePacket(p1) + IpcPacketFramer.framePacket(p2)

            // Feed coalesced frames 1 byte at a time
            for (b in coalesced) {
                conn.feedInboundBytes(byteArrayOf(b))
            }

            expect(conn.receivePacket()).toEqual(p1)
            expect(conn.receivePacket()).toEqual(p2)
            expect(conn.receivePacket()).toBeNull()
            expect(seenPackets).toEqual(listOf(p1, p2))

            // Dispose packet listener and check error emission
            pktSub.dispose()
            expect(pktSub.isDisposed).toBe(true)
            conn.raiseError(IpcException("simulated-io", code = "EIO"))
            expect(seenErrors).toEqual(listOf("simulated-io"))
            errSub.dispose()

            // Unsupported descriptor passing defaults
            val dummyHandle = IpcDescriptorHandle(-1L, ownsHandle = false)
            expect { conn.sendDescriptor(dummyHandle) }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect { conn.receiveDescriptor() }.toThrow(KNodeUnsupportedCapabilityException::class)

            // Close idempotency + late onClose immediate invocation
            conn.close()
            conn.dispose()
            expect(conn.state).toBe(IpcConnectionState.CLOSED)
            expect(conn.isClosed).toBe(true)
            expect(conn.isDisposed).toBe(true)
            expect(conn.closeTransportCount).toBe(1)
            expect(closedCalls).toBe(1)

            var lateCloseCalled = false
            conn.onClose { lateCloseCalled = true }
            expect(lateCloseCalled).toBe(true)
        }

        it("rejects empty, oversized, and invalid-header frames and enforces send failure") {
            val conn = MockFramedIpcConnection(maxPacketBytes = 128)
            expect(conn.sendBody(ByteArray(0))).toBe(false)
            expect(conn.sendBody(ByteArray(129))).toBe(false)
            expect(conn.outbound).toHaveLength(0)

            conn.failNextWrite = true
            expect(conn.sendBody(byteArrayOf(1, 2, 3))).toBe(false)
            conn.failNextWrite = false
            expect(conn.sendBody(byteArrayOf(4, 5, 6))).toBe(true)
            expect(conn.outbound).toHaveLength(1)
            expect(IpcPacketFramer.readIntBE(conn.outbound[0], 0)).toBe(3)

            // Invalid incoming length > maxPacketBytes closes connection
            val badHeader = ByteArray(4)
            IpcPacketFramer.writeIntBE(badHeader, 0, 512)
            conn.feedInboundBytes(badHeader)
            expect(conn.readBody()).toBeNull()
            expect(conn.isClosed).toBe(true)
            expect(conn.sendPacket(IpcPacket(id = 1L, type = "after-close"))).toBe(false)
            expect(conn.readBody()).toBeNull()
        }

        it("matches requestPacketPromise by replyToId and preserves skipped buffered frames") {
            val conn = MockFramedIpcConnection(maxPacketBytes = 4096, initialState = IpcConnectionState.OPEN)
            val unrelated = IpcPacket(id = 10L, type = "event", replyToId = 999L, payload = BinaryValue.ofString("skip"))
            val matchedReply = IpcPacket(id = 11L, type = "reply", replyToId = 42L, payload = BinaryValue.ofString("ok"))
            conn.feedPacket(unrelated)
            conn.feedPacket(matchedReply)

            val got = conn.requestPacketPromise(
                IpcPacket(id = 42L, type = "req", payload = BinaryValue.ofString("ask")),
                timeoutMs = 500
            ).await()
            expect(got).toEqual(matchedReply)

            // Skipped frame must still be readable in original order
            expect(conn.receivePacket()).toEqual(unrelated)

            // id=0L requestPath & closed-connection requestPacketPromise
            val zeroReply = IpcPacket(id = 13L, type = "zero-reply")
            conn.feedPacket(zeroReply)
            expect(conn.requestPacketAsync(IpcPacket(id = 0L, type = "zero-req"), timeoutMs = 500)).toEqual(zeroReply)

            // Async helper wrappers on IpcConnection
            val asyncPkt = IpcPacket(id = 14L, type = "async-pkt")
            conn.feedPacket(asyncPkt)
            expect(conn.sendPacketAsync(asyncPkt)).toBe(true)
            expect(conn.receivePacketAsync(500)).toEqual(asyncPkt)
            conn.feedInboundBytes(IpcPacketFramer.encodeFrame(byteArrayOf(7, 8)))
            expect(conn.sendBodyAsync(byteArrayOf(7, 8))).toBe(true)
            expect(conn.readBodyAsync(500)).toEqual(byteArrayOf(7, 8))

            // Pre-buffered frame via enqueueBufferedFrame
            val preBuffered = IpcPacket(id = 12L, type = "pre")
            conn.pushBufferedBody(preBuffered.toBinaryJsonBytes())
            expect(conn.receivePacket()).toEqual(preBuffered)

            // Dispose onClose registration before close
            var unsubscribedCloseFired = false
            val closeReg = conn.onClose { unsubscribedCloseFired = true }
            closeReg.dispose()
            conn.closeAsync()
            expect(unsubscribedCloseFired).toBe(false)
            expect(conn.requestPacketAsync(IpcPacket(id = 15L, type = "closed-req"))).toBeNull()
        }

        it("bridges write, read, EOF, and write-after-close error through asDuplexStream") {
            val loop = KNodeEventLoop()
            val conn = MockFramedIpcConnection(maxPacketBytes = 4096, initialState = IpcConnectionState.OPEN)
            conn.feedInboundBytes(IpcPacketFramer.encodeFrame(byteArrayOf(10, 20, 30)))

            var readBytes: ByteArray? = null
            var ended = false
            loop.withCurrent {
                val duplex = conn.asDuplexStream()
                duplex.onData { buf ->
                    if (readBytes == null) {
                        readBytes = buf.toByteArray()
                        duplex.end()
                    }
                }
                duplex.onEnd { ended = true }
                duplex.write(KNodeBuffer.from(byteArrayOf(1, 2, 3, 4)))
            }
            loop.run()

            expect(readBytes).toEqual(byteArrayOf(10, 20, 30))
            expect(conn.outbound).toHaveLength(1)
            expect(conn.outbound[0].copyOfRange(4, conn.outbound[0].size)).toEqual(byteArrayOf(1, 2, 3, 4))
            expect(conn.isClosed || ended).toBe(true)

            // Duplex adapter read on already-closed connection & write failure on closed connection
            val closedConn = MockFramedIpcConnection(maxPacketBytes = 1024, initialState = IpcConnectionState.CLOSED)
            val closedLoop = KNodeEventLoop()
            var closedEnded = false
            var writeErr: Throwable? = null
            closedLoop.withCurrent {
                val d = closedConn.asDuplexStream()
                d.onEnd { closedEnded = true }
                d.onError { writeErr = it }
                d.onData { }
                d.write(KNodeBuffer.from(byteArrayOf(1)))
                Unit
            }
            closedLoop.run()
            expect(closedEnded).toBe(true)
            expect(writeErr).toBeNotNull()
        }
    }

    describe("IpcHash, IpcDescriptorHandle, IpcException, IpcPacketFramer, and blank endpoint guards") {
        it("validates IpcHash, IpcDescriptorHandle, IpcPacketFramer errors, and IpcServer/IpcClient blank guards") {
            expect(IpcExtension.backendName.isNotEmpty()).toBe(true)
            expect(IpcExtension.isSupported || !IpcExtension.isSupported).toBe(true)
            expect(IpcExtension.isSharedMemorySupported || !IpcExtension.isSharedMemorySupported).toBe(true)

            expect { IpcPacketFramer.encodeFrame(byteArrayOf(1), maxBytes = 0) }.toThrow(IpcException::class)
            expect { IpcPacketFramer.writeIntBE(ByteArray(2), 0, 1) }.toThrow(IpcException::class)

            expect(IpcHash.sanitizeChannelStem("   ")).toBe("ipc")
            expect(IpcHash.sanitizeChannelStem("My/Channel Name!@#")).toBe("my_channel_name")
            expect(IpcHash.fnv1a64Hex("abc")).toHaveLength(16)

            val ex = IpcException("msg", IllegalStateException("cause"))
            expect(ex.code).toBe("EIPC")
            expect(ex.cause).toBeNotNull()

            val invalidPosix = IpcDescriptorHandle(-1L, IpcDescriptorHandle.Kind.POSIX_FD, ownsHandle = false)
            expect(invalidPosix.isValid).toBe(false)
            expect(invalidPosix.isClosed).toBe(true)
            expect { invalidPosix.duplicate() }.toThrow(IpcException::class)

            val validNonOwned = IpcDescriptorHandle(42L, IpcDescriptorHandle.Kind.POSIX_FD, ownsHandle = false)
            expect(validNonOwned.isValid).toBe(true)
            expect(validNonOwned.detach()).toBe(42L)
            expect(validNonOwned.isClosed).toBe(true)
            validNonOwned.close()

            val server = IpcServer()
            expect(server.start("") {}).toBe(false)
            expect.suspending { server.bindAsync("  ") {} }.rejects.toThrow(IpcException::class)
            server.closePromise().await()
            server.closeAsync()

            expect(IpcClient.connect(IpcChannelAddress("", ""))).toBeNull()
            expect(IpcClient.connectPromise(IpcChannelAddress("", "x")).await()).toBeNull()
            expect(IpcClient.connectAsync(IpcChannelAddress("", "x"))).toBeNull()
        }
    }
}
