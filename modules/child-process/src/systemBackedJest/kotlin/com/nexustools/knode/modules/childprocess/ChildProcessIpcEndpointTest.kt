@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import kotlin.concurrent.atomics.AtomicBoolean

private class ScriptedIpcTransport(
    private val chunks: ArrayDeque<Result<ByteArray?>>,
    private val failWrite: Boolean = false
) : ChildProcessIpcTransport {
    val written = mutableListOf<String>()
    val closed = AtomicBoolean(false)

    override fun writeAll(data: ByteArray): Boolean {
        if (closed.load() || failWrite) return false
        written.add(data.decodeToString())
        return true
    }

    override fun readChunk(maxBytes: Int): ByteArray? {
        if (closed.load() || chunks.isEmpty()) return null
        return chunks.removeFirst().getOrThrow()
    }

    override fun close() {
        closed.store(true)
    }
}

@JestSuite("ChildProcessIpcEndpoint")
val childProcessIpcEndpointSuite = jestSuite("ChildProcessIpcEndpoint") {
    describe("ChildProcessIpcEndpoint") {
        it("decodesChunkedCrLfLinesHandlesMalformedJsonWriteFailureAndDispose") {
            val loop = KNodeEventLoop()
            val prev = KNodeEventLoop.setCurrent(loop)
            try {
                // 1. Chunked frames across CRLF, empty lines, invalid JSON error, and normal EOF disconnect
                val chunks1 = ArrayDeque<Result<ByteArray?>>().apply {
                    addLast(Result.success(ByteArray(0)))
                    addLast(Result.success("{\"a\":".encodeToByteArray()))
                    addLast(Result.success("1}\r\n\n{\"b\":true}\nnot-json\n".encodeToByteArray()))
                    addLast(Result.success(null))
                }
                val t1 = ScriptedIpcTransport(chunks1)
                val received = mutableListOf<Any?>()
                val errors = mutableListOf<Throwable>()
                var disconnects = 0
                var readerFinished = 0

                lateinit var ep1: ChildProcessIpcEndpoint
                loop.withCurrent {
                    ep1 = ChildProcessIpcEndpoint(t1, loop = loop, manageLoopRef = true) {
                        readerFinished++
                    }
                    ep1.onMessage { received.add(it) }
                    ep1.onError { errors.add(it) }
                    ep1.onDisconnect { disconnects++ }
                    ep1.start()
                    expect(ep1.connected).toBe(true)
                    expect(ep1.isDisposed).toBe(false)
                    expect(ep1.send(mapOf("ping" to 1))).toBe(true)
                }
                loop.run()

                expect(received.size).toBe(2)
                expect((received[0] as Map<*, *>)["a"]).toBe(1L)
                expect((received[1] as Map<*, *>)["b"]).toBe(true)
                expect(errors.size).toBe(1)
                expect((errors[0] as? KNodeException)?.code).toBe("ERR_IPC_PROTOCOL")
                expect(disconnects).toBe(1)
                expect(readerFinished).toBe(1)
                expect(t1.written).toEqual(listOf("{\"ping\":1}\n"))
                expect(ep1.connected).toBe(false)

                // Sending after EOF disconnect throws ERR_IPC_CHANNEL_CLOSED; idempotent disconnect/dispose
                var afterErr: KNodeException? = null
                try {
                    ep1.send("late")
                } catch (err: KNodeException) {
                    afterErr = err
                }
                expect(afterErr?.code).toBe("ERR_IPC_CHANNEL_CLOSED")
                ep1.disconnect()
                ep1.dispose()
                ep1.dispose()
                expect(ep1.isDisposed).toBe(true)

                // 2. Failed writeAll disconnects and throws ERR_IPC_CHANNEL_CLOSED
                val t2 = ScriptedIpcTransport(ArrayDeque(), failWrite = true)
                var writeFailDisconnects = 0
                var writeFailCode: String? = null
                loop.withCurrent {
                    val ep2 = ChildProcessIpcEndpoint(t2, loop = loop, manageLoopRef = false)
                    ep2.onDisconnect { writeFailDisconnects++ }
                    try {
                        ep2.send("fail-write")
                    } catch (err: KNodeException) {
                        writeFailCode = err.code
                    }
                    ep2.dispose()
                }
                loop.run()
                expect(writeFailCode).toBe("ERR_IPC_CHANNEL_CLOSED")
                expect(writeFailDisconnects).toBe(1)

                // 3. Transport readChunk throwing non-CancellationException emits "error" + "disconnect"
                val chunks3 = ArrayDeque<Result<ByteArray?>>().apply {
                    addLast(Result.failure(KNodeException("read-boom", code = "EIO")))
                }
                val t3 = ScriptedIpcTransport(chunks3)
                var readErrCode: String? = null
                var readErrDisconnect = false
                loop.withCurrent {
                    val ep3 = ChildProcessIpcEndpoint(t3, loop = loop, manageLoopRef = true)
                    ep3.onError { readErrCode = (it as? KNodeException)?.code }
                    ep3.onDisconnect { readErrDisconnect = true }
                    ep3.start()
                }
                loop.run()
                expect(readErrCode).toBe("EIO")
                expect(readErrDisconnect).toBe(true)

                // 4. Multiple frames per chunk, CR stripping, and dispose while active
                val chunks4 = ArrayDeque<Result<ByteArray?>>().apply {
                    addLast(Result.success("{\"x\":1}\r\n{\"y\":2}\r\n".encodeToByteArray()))
                    addLast(Result.success("partial-no-nl".encodeToByteArray()))
                    addLast(Result.success(null))
                }
                val t4 = ScriptedIpcTransport(chunks4)
                val msgs4 = mutableListOf<Any?>()
                var disc4 = 0
                lateinit var ep4: ChildProcessIpcEndpoint
                loop.withCurrent {
                    ep4 = ChildProcessIpcEndpoint(t4, loop = loop, manageLoopRef = false)
                    ep4.onMessage { msgs4.add(it) }
                    ep4.onDisconnect { disc4++ }
                    ep4.start()
                    expect(ep4.send(null)).toBe(true)
                }
                loop.run()
                ep4.dispose()
                expect(msgs4.size).toBe(2)
                expect(disc4).toBe(1)
                expect(t4.written).toEqual(listOf("null\n"))
            } finally {
                KNodeEventLoop.setCurrent(prev)
            }
        }
    }
}
