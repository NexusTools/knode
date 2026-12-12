package com.nexustools.knode.jvm

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.system.io.KNodeIoDispatcher
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.lang.invoke.MethodHandle
import java.net.StandardProtocolFamily
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption

@JestSuite("KNodeJvmStreamsAndBackend")
val knodeJvmStreamsAndBackendSuite = jestSuite("KNodeJvmStreamsAndBackend") {
    describe("KNodeJvmStreamsAndBackend") {
        it("consoleReadableSupportsReadUnshiftPipeListenersAndErrors") {
            val io = KNodeIoDispatcher(maxWorkers = 2)
            val loop = KNodeEventLoop()
            try {
                val stream = ByteArrayInputStream("hello-world".encodeToByteArray())
                val readable = KNodeJvmConsoleReadable(stream, io)
                expect(readable.isReadable).toBe(true)
                expect(readable.isPaused).toBe(false)
                expect(readable.isEnded).toBe(false)
                expect(readable.bytesRead).toBe(0L)
                readable.byteOrder = KNodeByteOrder.BIG_ENDIAN
                expect(readable.byteOrder).toBe(KNodeByteOrder.BIG_ENDIAN)

                readable.pause()
                expect(readable.isPaused).toBe(true)
                readable.resume()
                expect(readable.isPaused).toBe(false)

                val dataChunks = mutableListOf<String>()
                var ended = false
                var closed = false
                val dDisp = readable.onData { dataChunks.add(it.toString()) }
                val eDisp = readable.onEnd { ended = true }
                val errDisp = readable.onError { }
                val cDisp = readable.onClose { closed = true }

                readable.unshift(KNodeBuffer.EMPTY)
                readable.unshift(KNodeBuffer.from("PRE:"))
                var first: KNodeBuffer? = null
                var rest: KNodeBuffer? = null
                var emptyRead: KNodeBuffer? = KNodeBuffer.from("nonnull")
                loop.nextTick {
                    readable.read(0).then { emptyRead = it }
                    readable.read(16).then { first = it }
                    readable.readAll().then { rest = it }
                }
                loop.run()
                expect(emptyRead).toBeNull()
                expect(first?.toString()).toBe("PRE:")
                expect(rest?.toString()).toBe("hello-world")
                expect(ended).toBe(true)
                expect(readable.isEnded).toBe(true)
                expect(readable.isReadable).toBe(false)
                expect(readable.bytesRead).toBe(11L)
                expect(dataChunks).toEqual(listOf("hello-world"))

                dDisp.dispose()
                eDisp.dispose()
                errDisp.dispose()
                loop.nextTick { readable.close() }
                loop.run()
                expect(closed).toBe(true)
                expect(readable.isDisposed).toBe(true)
                readable.dispose() // idempotent
                cDisp.dispose()

                // Pipe test with endDestination=true and false
                val pipeLoop = KNodeEventLoop()
                val src1 = KNodeJvmConsoleReadable(ByteArrayInputStream("pipe-data".encodeToByteArray()), io)
                val sink1Out = ByteArrayOutputStream()
                val sink1 = KNodeJvmConsoleWritable(sink1Out)
                var pipedCount = -1L
                pipeLoop.nextTick {
                    src1.pipe(sink1, endDestination = true).then { pipedCount = it }
                }
                pipeLoop.run()
                expect(pipedCount).toBe(9L)
                expect(sink1Out.toString()).toBe("pipe-data")
                expect(sink1.isFinished).toBe(true)

                val src2 = KNodeJvmConsoleReadable(ByteArrayInputStream("more".encodeToByteArray()), io)
                val sink2Out = ByteArrayOutputStream()
                val sink2 = KNodeJvmConsoleWritable(sink2Out)
                var piped2 = -1L
                pipeLoop.nextTick {
                    src2.pipe(sink2, endDestination = false).then { piped2 = it }
                }
                pipeLoop.run()
                expect(piped2).toBe(4L)
                expect(sink2.isFinished).toBe(false)

                // Failing InputStream -> EIO
                val failingIn = object : InputStream() {
                    override fun read(): Int = throw IOException("disk read error")
                    override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException("disk read error")
                }
                val badReadable = KNodeJvmConsoleReadable(failingIn, io)
                var readErr: Throwable? = null
                var readAllErr: Throwable? = null
                pipeLoop.nextTick {
                    badReadable.read(8).catchError { readErr = it; null }
                    badReadable.readAll().catchError { readAllErr = it; KNodeBuffer.EMPTY }
                }
                pipeLoop.run()
                expect((readErr as? KNodeSystemException)?.code).toBe("EIO")
                expect((readAllErr as? KNodeSystemException)?.code).toBe("EIO")
            } finally {
                io.close()
            }
        }

        it("consoleWritableHandlesWritesFlushEndDisposeAndIoErrors") {
            val out = ByteArrayOutputStream()
            var streamClosed = false
            val trackedOut = object : OutputStream() {
                override fun write(b: Int) = out.write(b)
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                override fun flush() = out.flush()
                override fun close() {
                    streamClosed = true
                }
            }
            val writable = KNodeJvmConsoleWritable(trackedOut, closeUnderlyingOnDispose = true)
            expect(writable.isWritable).toBe(true)
            expect(writable.isFinished).toBe(false)
            expect(writable.bytesWritten).toBe(0L)

            var drains = 0
            var finishes = 0
            var closes = 0
            writable.onDrain { drains++ }
            writable.onFinish { finishes++ }
            writable.onClose { closes++ }

            expect(writable.write(KNodeBuffer.EMPTY)).toBe(true)
            expect(writable.write(KNodeBuffer.from("abc"))).toBe(true)
            expect(writable.bytesWritten).toBe(3L)

            val loop = KNodeEventLoop()
            loop.nextTick {
                writable.flush()
                writable.end(KNodeBuffer.from("def"))
                writable.end(null) // idempotent finish notification
            }
            loop.run()
            expect(drains).toBe(1)
            expect(finishes).toBe(1)
            expect(out.toString()).toBe("abcdef")
            expect(writable.isFinished).toBe(true)
            expect(writable.isWritable).toBe(false)

            var pipeErr: KNodeSystemException? = null
            try {
                writable.write(KNodeBuffer.from("after-end"))
            } catch (err: KNodeSystemException) {
                pipeErr = err
            }
            expect(pipeErr).toBeNotNull()
            expect(pipeErr!!.code).toBe("EPIPE")

            loop.nextTick { writable.close() }
            loop.run()
            expect(streamClosed).toBe(true)
            expect(closes).toBe(1)
            expect(writable.isDisposed).toBe(true)
            writable.dispose() // idempotent

            // Failing OutputStream -> EIO
            val failingOut = object : OutputStream() {
                override fun write(b: Int) = throw IOException("broken out")
                override fun write(b: ByteArray, off: Int, len: Int) = throw IOException("broken out")
                override fun flush() = throw IOException("broken flush")
                override fun close() = throw IOException("broken close")
            }
            val badWritable = KNodeJvmConsoleWritable(failingOut, closeUnderlyingOnDispose = true)
            var errCount = 0
            badWritable.onError { errCount++ }
            expect { badWritable.write(KNodeBuffer.from("x")) }.toThrow(KNodeSystemException::class)
            var flushErr: Throwable? = null
            var endErr: Throwable? = null
            loop.nextTick {
                badWritable.flush().catchError { flushErr = it }
                badWritable.end(null).catchError { endErr = it }
            }
            loop.run()
            expect((flushErr as? KNodeSystemException)?.code).toBe("EIO")
            expect((endErr as? KNodeSystemException)?.code).toBe("EIO")
            expect { badWritable.dispose() }.toThrow(KNodeSystemException::class)
            expect(errCount).toBe(4)
        }

        it("processBackendIoSupportEventLoopHookAndFfmLookupWorkThoroughly") {
            val backend = KNodeJvmProcessBackend(initialArgs = listOf("app", "--arg"))
            expect(backend.argv).toEqual(listOf("app", "--arg"))
            expect(backend.pid).toBeGreaterThan(0)
            expect(backend.ppid).toBeGreaterThanOrEqual(0)
            expect(backend.platform.isNotBlank()).toBe(true)
            expect(backend.arch.isNotBlank()).toBe(true)
            expect(backend.execPath.isNotBlank()).toBe(true)
            expect(backend.execArgv.size).toBeGreaterThanOrEqual(0)
            expect(backend.hrtimeNanos()).toBeGreaterThan(0L)
            expect(backend.memoryUsage().rss).toBeGreaterThan(0L)

            backend.setEnv("KNODE_JVM_BACKEND_KEY", "val")
            expect(backend.getEnv("KNODE_JVM_BACKEND_KEY")).toBe("val")
            expect(backend.envSnapshot()["KNODE_JVM_BACKEND_KEY"]).toBe("val")
            backend.unsetEnv("KNODE_JVM_BACKEND_KEY")
            expect(backend.getEnv("KNODE_JVM_BACKEND_KEY")).toBeNull()

            val originalCwd = backend.cwd()
            val tempDir = Files.createTempDirectory("knode-jvm-test").toFile()
            val tempFile = Files.createTempFile(tempDir.toPath(), "notadir", ".txt").toFile()
            try {
                expect { backend.chdir("") }.toThrow(KNodeSystemException::class)
                expect { backend.chdir(tempFile.absolutePath) }.toThrow(KNodeSystemException::class)
                backend.chdir(tempDir.absolutePath)
                expect(backend.cwd()).toBe(tempDir.canonicalPath)
            } finally {
                backend.chdir(originalCwd)
                tempFile.delete()
                tempDir.delete()
            }

            expect(backend.kill(backend.pid, "0")).toBe(true)
            expect { backend.kill(-1, "0") }.toThrow(KNodeSystemException::class)
            expect { backend.kill(999_999_999, "0") }.toThrow(KNodeSystemException::class)

            // IoSupport edge cases + FileChannel.transferTo
            expect(KNodeJvmIoSupport.fromNioByteBuffer(ByteBuffer.allocate(0))).toEqual(KNodeBuffer.EMPTY)
            expect(KNodeJvmIoSupport.writeFully(KNodeJvmIoSupport.openPipe().sink().also { it.close() }, KNodeBuffer.EMPTY)).toBe(0)
            val closedPipe = KNodeJvmIoSupport.openPipe()
            closedPipe.sink().close()
            closedPipe.source().close()
            expect(KNodeJvmIoSupport.readFully(closedPipe.source(), 0)).toEqual(KNodeBuffer.EMPTY)
            expect { KNodeJvmIoSupport.readFully(closedPipe.source(), 4) }.toThrow(KNodeSystemException::class)
            expect { KNodeJvmIoSupport.writeFully(closedPipe.sink(), KNodeBuffer.from("x")) }.toThrow(KNodeSystemException::class)

            KNodeJvmIoSupport.openSelector().close()
            KNodeJvmIoSupport.openDatagramChannel().close()

            val xferFile = Files.createTempFile("knode-xfer", ".bin")
            try {
                Files.write(xferFile, "transfer-payload".encodeToByteArray())
                val p = KNodeJvmIoSupport.openPipe()
                FileChannel.open(xferFile, StandardOpenOption.READ).use { fc ->
                    val transferred = KNodeJvmIoSupport.transferAll(fc, p.sink())
                    expect(transferred).toBe(16L)
                }
                p.sink().close()
                expect(KNodeJvmIoSupport.readFully(p.source(), 16).toString()).toBe("transfer-payload")
                p.source().close()
            } finally {
                Files.deleteIfExists(xferFile)
            }

            // EventLoopHook selectAndWake & close
            val hook = KNodeJvmEventLoopHook(threadNamePrefix = "knode-test-hook")
            expect(hook.isClosed).toBe(false)
            expect(hook.currentTimeMillis()).toBeGreaterThan(0L)
            expect(hook.monotonicNanos()).toBeGreaterThan(0L)
            expect(hook.selectAndWake(0L)).toBe(0)
            expect(hook.selectAndWake(2L)).toBe(0)
            hook.wakeUp()
            expect(hook.selectAndWake(50L)).toBe(0)
            val fut = hook.scheduleTimer(1L) {}
            fut.get()
            hook.close()
            expect(hook.isClosed).toBe(true)
            hook.close() // idempotent
            expect(hook.selectAndWake(10L)).toBe(0)

            // FFM lookup
            if (KNodeJvmFfmLookup.isSupported()) {
                val ffm = KNodeJvmFfmLookup.open()
                expect(ffm.findSymbolInDefaultLookup("strlen")).toBeNotNull()
                expect(ffm.findSymbolInDefaultLookup("__knode_definitely_missing_symbol__")).toBeNull()
                ffm.newConfinedArena().use { arena ->
                    expect {
                        ffm.loadLibraryLookup("nonexistent_knode_lib_xyz_999", arena)
                    }.toThrow(Throwable::class)
                }
                ffm.newSharedArena().use {
                    val absSym = ffm.findSymbol(ffm.defaultLookup, "abs")
                    if (absSym != null) {
                        val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
                        val mlClass = Class.forName("java.lang.foreign.MemoryLayout")
                        val vlClass = Class.forName("java.lang.foreign.ValueLayout")
                        val jInt = vlClass.getField("JAVA_INT").get(null)
                        val layoutArr = java.lang.reflect.Array.newInstance(mlClass, 1)
                        java.lang.reflect.Array.set(layoutArr, 0, jInt)
                        val desc = fdClass.getMethod("of", mlClass, layoutArr.javaClass).invoke(null, jInt, layoutArr)!!
                        val mh = ffm.downcallHandle(absSym, desc) as MethodHandle
                        val res = mh.invoke(-42) as Int
                        expect(res).toBe(42)
                    }
                }
            } else {
                expect { KNodeJvmFfmLookup.open() }.toThrow(KNodeUnsupportedCapabilityException::class)
                expect(KNodeJvmIoSupport.isFfmSupported()).toBe(false)
                expect { KNodeJvmIoSupport.openFfmLookup() }.toThrow(KNodeUnsupportedCapabilityException::class)
            }
        }

        it("jvmIoSupportCoversUnixDomainSocketsDatagramFamiliesBuffersAndTransferErrors") {
            // Sliced KNodeBuffer <-> NIO ByteBuffer round-trip
            val slice = KNodeBuffer.from("0123456789").subarray(2, 7)
            val nioSlice = KNodeJvmIoSupport.toNioByteBuffer(slice)
            expect(nioSlice.remaining()).toBe(5)
            nioSlice.position(1)
            expect(KNodeJvmIoSupport.fromNioByteBuffer(nioSlice).toString()).toBe("3456")

            // Protocol family DatagramChannel variants
            KNodeJvmIoSupport.openDatagramChannel(StandardProtocolFamily.INET).close()
            try {
                KNodeJvmIoSupport.openDatagramChannel(StandardProtocolFamily.INET6).close()
            } catch (_: KNodeSystemException) {
                // Acceptable if IPv6 stack is disabled in container
            }

            // Empty file transfer & closed sink IOException -> EIO
            val emptyFile = Files.createTempFile("knode-xfer-empty", ".bin")
            val nonEmptyFile = Files.createTempFile("knode-xfer-err", ".bin")
            try {
                Files.write(nonEmptyFile, "payload".encodeToByteArray())
                val emptyPipe = KNodeJvmIoSupport.openPipe()
                try {
                    FileChannel.open(emptyFile, StandardOpenOption.READ).use { fc ->
                        expect(KNodeJvmIoSupport.transferAll(fc, emptyPipe.sink())).toBe(0L)
                    }
                } finally {
                    emptyPipe.sink().close()
                    emptyPipe.source().close()
                }

                val closedSinkPipe = KNodeJvmIoSupport.openPipe()
                closedSinkPipe.sink().close()
                closedSinkPipe.source().close()
                FileChannel.open(nonEmptyFile, StandardOpenOption.READ).use { fc ->
                    var ex: KNodeSystemException? = null
                    try {
                        KNodeJvmIoSupport.transferAll(fc, closedSinkPipe.sink())
                    } catch (err: KNodeSystemException) {
                        ex = err
                    }
                    expect(ex).toBeNotNull()
                    expect(ex!!.code).toBe("EIO")
                }
            } finally {
                Files.deleteIfExists(emptyFile)
                Files.deleteIfExists(nonEmptyFile)
            }

            // FFM bridge shortcuts on KNodeJvmIoSupport
            expect(KNodeJvmIoSupport.isFfmSupported()).toBe(KNodeJvmFfmLookup.isSupported())
            if (KNodeJvmIoSupport.isFfmSupported()) {
                expect(KNodeJvmIoSupport.openFfmLookup()).toBeNotNull()
            }

            // UNIX domain socket support & round-trip / unsupported capability handling
            val tempSockPath = Files.createTempDirectory("knode-uds").resolve("test.sock").toAbsolutePath()
            try {
                if (KNodeJvmIoSupport.isUnixDomainSocketSupported()) {
                    val addr = KNodeJvmIoSupport.createUnixDomainSocketAddress(tempSockPath.toString())
                    expect(addr).toBeNotNull()
                    KNodeJvmIoSupport.openUnixServerSocketChannel(tempSockPath.toString()).use { server ->
                        KNodeJvmIoSupport.openUnixSocketChannel(tempSockPath.toString()).use { client ->
                            server.accept().use { accepted ->
                                expect(KNodeJvmIoSupport.writeFully(client, KNodeBuffer.from("uds"))).toBe(3)
                                client.shutdownOutput()
                                expect(KNodeJvmIoSupport.readFully(accepted, 8).toString()).toBe("uds")
                            }
                        }
                    }
                    expect {
                        KNodeJvmIoSupport.openUnixSocketChannel(tempSockPath.parent.resolve("missing.sock").toString())
                    }.toThrow(KNodeSystemException::class)
                    expect {
                        KNodeJvmIoSupport.openUnixServerSocketChannel(tempSockPath.parent.resolve("missing-dir").resolve("s.sock").toString())
                    }.toThrow(KNodeSystemException::class)
                } else {
                    expect {
                        KNodeJvmIoSupport.createUnixDomainSocketAddress(tempSockPath.toString())
                    }.toThrow(KNodeUnsupportedCapabilityException::class)
                    expect {
                        KNodeJvmIoSupport.openUnixSocketChannel(null)
                    }.toThrow(KNodeUnsupportedCapabilityException::class)
                    expect {
                        KNodeJvmIoSupport.openUnixServerSocketChannel(null)
                    }.toThrow(KNodeUnsupportedCapabilityException::class)
                }
            } finally {
                Files.deleteIfExists(tempSockPath)
                Files.deleteIfExists(tempSockPath.parent)
            }
        }
    }
}
