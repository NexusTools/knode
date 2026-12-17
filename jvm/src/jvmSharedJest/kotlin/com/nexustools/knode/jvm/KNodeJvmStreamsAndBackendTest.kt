package com.nexustools.knode.jvm

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeException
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
                var emittedError: Throwable? = null
                badReadable.onError { emittedError = it }
                pipeLoop.nextTick {
                    badReadable.read(8).catchError { readErr = it; null }
                    badReadable.readAll().catchError { readAllErr = it; KNodeBuffer.EMPTY }
                }
                pipeLoop.run()
                expect((readErr as? KNodeSystemException)?.code).toBe("EIO")
                expect((readAllErr as? KNodeSystemException)?.code).toBe("EIO")
                expect((emittedError as? KNodeSystemException)?.code).toBe("EIO")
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
            var unknownSigErr: KNodeException? = null
            try {
                backend.kill(backend.pid, "SIGBOGUS")
            } catch (err: KNodeException) {
                unknownSigErr = err
            }
            expect(unknownSigErr?.code).toBe("ERR_UNKNOWN_SIGNAL")
            expect { backend.kill(backend.pid, "SIGUSR1") }.toThrow(KNodeUnsupportedCapabilityException::class)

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

        it("coversReadablePipeBackpressureErrorsWritableDisposablesPlatformNormalizationAndFfmEdgeCases") {
            val io = KNodeIoDispatcher(maxWorkers = 2)
            try {
                // 1. Readable unshift before readAll, pause/resume during pipe, backpressure onDrain, and pipe errors
                val loop = KNodeEventLoop()
                val r1 = KNodeJvmConsoleReadable(ByteArrayInputStream("body".encodeToByteArray()), io)
                r1.unshift(KNodeBuffer.from("head-"))
                var allStr = ""
                loop.nextTick {
                    r1.readAll().then { allStr = it.toString() }
                }
                loop.run()
                expect(allStr).toBe("head-body")

                // Pipe with backpressure (first write returns false, then onDrain triggers) and paused start
                val pipeLoop = KNodeEventLoop()
                val rPaused = KNodeJvmConsoleReadable(ByteArrayInputStream("paused-pipe".encodeToByteArray()), io)
                rPaused.pause()
                val drainWaiters = mutableListOf<() -> Unit>()
                val writtenChunks = mutableListOf<String>()
                var backpressureSinkEnded = false
                fun mkDisposable() = object : com.nexustools.knode.io.KNodeDisposable {
                    override var isDisposed: Boolean = false
                    override fun dispose() { isDisposed = true }
                }
                val bpSink = object : com.nexustools.knode.io.KNodeWritable {
                    override val isWritable: Boolean = true
                    override val isFinished: Boolean get() = backpressureSinkEnded
                    override val bytesWritten: Long = 0L
                    override var highWaterMark: Int = 4
                    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
                    override val isDisposed: Boolean = false
                    var writes = 0
                    override fun write(buffer: KNodeBuffer): Boolean {
                        writtenChunks.add(buffer.toString())
                        writes++
                        return writes > 1
                    }
                    override fun flush() = com.nexustools.knode.promise.KNodePromise.resolve(Unit, pipeLoop)
                    override fun end(finalBuffer: KNodeBuffer?) = com.nexustools.knode.promise.KNodePromise.resolve(Unit, pipeLoop).also {
                        backpressureSinkEnded = true
                    }
                    override fun onDrain(listener: () -> Unit) = mkDisposable().also {
                        drainWaiters.add(listener)
                    }
                    override fun onFinish(listener: () -> Unit) = mkDisposable()
                    override fun onError(listener: (Throwable) -> Unit) = mkDisposable()
                    override fun onClose(listener: () -> Unit) = mkDisposable()
                    override fun close() = com.nexustools.knode.promise.KNodePromise.resolve(Unit, pipeLoop)
                    override fun dispose() {}
                }
                var pipedTotal = -1L
                pipeLoop.nextTick {
                    rPaused.pipe(bpSink, endDestination = true).then { pipedTotal = it }
                    pipeLoop.setTimeout(5L) {
                        rPaused.resume()
                        pipeLoop.setTimeout(10L) {
                            drainWaiters.toList().forEach { it() }
                        }
                    }
                }
                pipeLoop.run()
                expect(pipedTotal).toBe(11L)
                expect(writtenChunks.joinToString("")).toBe("paused-pipe")

                // Pipe where destination.write returns false and emits error, plus throwing write, plus failing read/end
                val errLoop = KNodeEventLoop()
                val rErr1 = KNodeJvmConsoleReadable(ByteArrayInputStream("abc".encodeToByteArray()), io)
                var sinkErrTarget: ((Throwable) -> Unit)? = null
                val bpErrorSink = object : com.nexustools.knode.io.KNodeWritable {
                    override val isWritable: Boolean = true
                    override val isFinished: Boolean = false
                    override val bytesWritten: Long = 0L
                    override var highWaterMark: Int = 4
                    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
                    override val isDisposed: Boolean = false
                    override fun write(buffer: KNodeBuffer): Boolean = false
                    override fun flush() = com.nexustools.knode.promise.KNodePromise.resolve(Unit, errLoop)
                    override fun end(finalBuffer: KNodeBuffer?) = com.nexustools.knode.promise.KNodePromise.resolve(Unit, errLoop)
                    override fun onDrain(listener: () -> Unit) = mkDisposable()
                    override fun onFinish(listener: () -> Unit) = mkDisposable()
                    override fun onError(listener: (Throwable) -> Unit) = mkDisposable().also {
                        sinkErrTarget = listener
                    }
                    override fun onClose(listener: () -> Unit) = mkDisposable()
                    override fun close() = com.nexustools.knode.promise.KNodePromise.resolve(Unit, errLoop)
                    override fun dispose() {}
                }
                var caughtBpErr: Throwable? = null
                var caughtThrowWrite: Throwable? = null
                var caughtReadFail: Throwable? = null
                var caughtEndFail: Throwable? = null
                val throwingSink = object : com.nexustools.knode.io.KNodeWritable {
                    override val isWritable: Boolean = true
                    override val isFinished: Boolean = false
                    override val bytesWritten: Long = 0L
                    override var highWaterMark: Int = 4
                    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
                    override val isDisposed: Boolean = false
                    override fun write(buffer: KNodeBuffer): Boolean = throw IllegalStateException("sink-write-boom")
                    override fun flush() = com.nexustools.knode.promise.KNodePromise.reject<Unit>(IllegalStateException("flush-boom"), errLoop)
                    override fun end(finalBuffer: KNodeBuffer?) = com.nexustools.knode.promise.KNodePromise.reject<Unit>(IllegalStateException("end-boom"), errLoop)
                    override fun onDrain(listener: () -> Unit) = mkDisposable()
                    override fun onFinish(listener: () -> Unit) = mkDisposable()
                    override fun onError(listener: (Throwable) -> Unit) = mkDisposable()
                    override fun onClose(listener: () -> Unit) = mkDisposable()
                    override fun close() = com.nexustools.knode.promise.KNodePromise.resolve(Unit, errLoop)
                    override fun dispose() {}
                }
                val failingReadForPipe = KNodeJvmConsoleReadable(object : InputStream() {
                    override fun read(): Int = throw IOException("pipe-read-boom")
                    override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException("pipe-read-boom")
                }, io)
                val disposedForPipe = KNodeJvmConsoleReadable(ByteArrayInputStream(ByteArray(0)), io)
                disposedForPipe.dispose()

                errLoop.nextTick {
                    rErr1.pipe(bpErrorSink).catchError { caughtBpErr = it; -1L }
                    errLoop.setTimeout(10L) {
                        sinkErrTarget?.invoke(IllegalStateException("sink-async-err"))
                    }
                    val rThrow = KNodeJvmConsoleReadable(ByteArrayInputStream("x".encodeToByteArray()), io)
                    rThrow.pipe(throwingSink).catchError { caughtThrowWrite = it; -1L }
                    failingReadForPipe.pipe(bpSink).catchError { caughtReadFail = it; -1L }
                    disposedForPipe.pipe(throwingSink, endDestination = true).catchError { caughtEndFail = it; -1L }
                }
                errLoop.run()
                expect(caughtBpErr?.message).toBe("sink-async-err")
                expect(caughtThrowWrite?.message).toBe("sink-write-boom")
                expect((caughtReadFail as? KNodeSystemException)?.code).toBe("EIO")
                expect(caughtEndFail?.message).toBe("end-boom")

                // Readable paused dispose unblocks resume listeners
                val rPausedDispose = KNodeJvmConsoleReadable(ByteArrayInputStream("z".encodeToByteArray()), io)
                rPausedDispose.pause()
                errLoop.nextTick {
                    rPausedDispose.pipe(bpSink)
                    errLoop.setTimeout(5L) { rPausedDispose.dispose() }
                }
                errLoop.run()

                // 2. ConsoleWritable listener disposables (including double dispose)
                val cw = KNodeJvmConsoleWritable(ByteArrayOutputStream())
                val wd1 = cw.onDrain {}
                val wd2 = cw.onFinish {}
                val wd3 = cw.onError {}
                val wd4 = cw.onClose {}
                expect(wd1.isDisposed).toBe(false)
                wd1.dispose()
                wd1.dispose()
                expect(wd1.isDisposed).toBe(true)
                wd2.dispose()
                wd3.dispose()
                wd4.dispose()

                // 3. ProcessBackend user.dir fallbacks & PlatformRuntime OS/Arch/Kill branches
                val origUserDir = System.getProperty("user.dir")
                val origOsName = System.getProperty("os.name")
                val origOsArch = System.getProperty("os.arch")
                try {
                    System.setProperty("user.dir", "")
                    expect(KNodeJvmProcessBackend().cwd()).toBe("/")
                    System.setProperty("user.dir", "/nonexistent_knode_dir_999")
                    expect(KNodeJvmProcessBackend().cwd()).toBe("/nonexistent_knode_dir_999")

                    val isAndroid = KNodeJvmPlatformRuntime.normalizedOsPlatform() == "android"
                    if (!isAndroid) {
                        val osExpectations = listOf(
                            "Windows 11" to "win32",
                            "Mac OS X" to "darwin",
                            "Linux" to "linux",
                            "FreeBSD" to "freebsd",
                            "OpenBSD" to "openbsd",
                            "SunOS" to "sunos",
                            "AIX" to "aix",
                            "Plan9" to "plan9",
                            "" to "unknown"
                        )
                        for ((rawOs, expectedOs) in osExpectations) {
                            System.setProperty("os.name", rawOs)
                            expect(KNodeJvmPlatformRuntime.normalizedOsPlatform()).toBe(expectedOs)
                        }
                    }

                    val archExpectations = buildList {
                        add("amd64" to "x64")
                        add("aarch64" to "arm64")
                        add("i386" to "ia32")
                        add("armv7l" to "arm")
                        if (!isAndroid) {
                            add("ppc64le" to "ppc64")
                        }
                        add("s390x" to "s390x")
                        add("riscv64" to "riscv64")
                        add("sparc64" to "sparc64")
                        add("" to "unknown")
                    }
                    for ((rawArch, expectedArch) in archExpectations) {
                        System.setProperty("os.arch", rawArch)
                        expect(KNodeJvmPlatformRuntime.normalizedCpuArch()).toBe(expectedArch)
                    }
                } finally {
                    if (origUserDir != null) System.setProperty("user.dir", origUserDir) else System.clearProperty("user.dir")
                    if (origOsName != null) System.setProperty("os.name", origOsName) else System.clearProperty("os.name")
                    if (origOsArch != null) System.setProperty("os.arch", origOsArch) else System.clearProperty("os.arch")
                }

                // Signal 0 liveness check & invalid PID ESRCH check (real Process.pid() kill covered in jvmJest)
                if (!System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
                    expect(KNodeJvmPlatformRuntime.killProcess(KNodeJvmPlatformRuntime.currentPid(), "0")).toBe(true)
                    var killErrCode: String? = null
                    try {
                        KNodeJvmPlatformRuntime.killProcess(-999_999, "SIGTERM")
                    } catch (err: KNodeSystemException) {
                        killErrCode = err.code
                    }
                    expect(killErrCode).toBe("ESRCH")
                }

                // 4. KNodeJvmIoSupport zero-write channels, UDS null-path channels, and invalid UDS paths
                val zeroSink = object : java.nio.channels.WritableByteChannel {
                    override fun write(src: java.nio.ByteBuffer): Int = 0
                    override fun isOpen(): Boolean = true
                    override fun close() {}
                }
                expect(KNodeJvmIoSupport.writeFully(zeroSink, KNodeBuffer.from("abc"))).toBe(0)
                val zeroTransferFile = Files.createTempFile("knode-zero-xfer", ".bin")
                try {
                    Files.write(zeroTransferFile, "abc".encodeToByteArray())
                    FileChannel.open(zeroTransferFile, StandardOpenOption.READ).use { fc ->
                        expect(KNodeJvmIoSupport.transferAll(fc, zeroSink)).toBe(0L)
                    }
                } finally {
                    Files.deleteIfExists(zeroTransferFile)
                }

                if (KNodeJvmIoSupport.isUnixDomainSocketSupported()) {
                    KNodeJvmIoSupport.openUnixSocketChannel(null).close()
                    KNodeJvmIoSupport.openUnixServerSocketChannel(null).close()
                    // NUL byte in UDS path triggers InvalidPathException -> InvocationTargetException -> EINVAL
                    val invalidUdsPath = "/tmp/bad\u0000uds.sock"
                    var einvalErr: KNodeSystemException? = null
                    try {
                        KNodeJvmIoSupport.createUnixDomainSocketAddress(invalidUdsPath)
                    } catch (err: KNodeSystemException) {
                        einvalErr = err
                    }
                    expect(einvalErr?.code).toBe("EINVAL")

                    // Real UDS bind, connect error (missing socket / address-in-use), pipe + failing channel EIO checks
                    val udsSockFile = Files.createTempFile("knode-uds-", ".sock")
                    val udsPath = udsSockFile.toAbsolutePath().toString()
                    Files.deleteIfExists(udsSockFile)
                    val serverSock = KNodeJvmIoSupport.openUnixServerSocketChannel(udsPath)
                    try {
                        var bindErr: Throwable? = null
                        try {
                            KNodeJvmIoSupport.openUnixServerSocketChannel(udsPath).close()
                        } catch (err: Throwable) {
                            bindErr = err
                        }
                        expect(bindErr is KNodeSystemException).toBe(true)

                        val clientSock = KNodeJvmIoSupport.openUnixSocketChannel(udsPath)
                        clientSock.close()
                    } finally {
                        serverSock.close()
                        Files.deleteIfExists(udsSockFile)
                    }

                    var missingConnectErr: KNodeSystemException? = null
                    try {
                        KNodeJvmIoSupport.openUnixSocketChannel(udsPath)
                    } catch (err: KNodeSystemException) {
                        missingConnectErr = err
                    }
                    expect(missingConnectErr != null).toBe(true)
                }

                // DatagramChannel, Pipe, empty write/read, and IOException -> EIO translation
                KNodeJvmIoSupport.openDatagramChannel().close()
                KNodeJvmIoSupport.openDatagramChannel(java.net.StandardProtocolFamily.INET).close()
                val pipe = KNodeJvmIoSupport.openPipe()
                pipe.sink().close()
                pipe.source().close()

                expect(KNodeJvmIoSupport.writeFully(zeroSink, KNodeBuffer.EMPTY)).toBe(0)
                val throwingReadable = object : java.nio.channels.ReadableByteChannel {
                    override fun read(dst: java.nio.ByteBuffer): Int = throw java.io.IOException("read-fail")
                    override fun isOpen(): Boolean = true
                    override fun close() {}
                }
                val throwingWritable = object : java.nio.channels.WritableByteChannel {
                    override fun write(src: java.nio.ByteBuffer): Int = throw java.io.IOException("write-fail")
                    override fun isOpen(): Boolean = true
                    override fun close() {}
                }
                expect(KNodeJvmIoSupport.readFully(throwingReadable, 0).length).toBe(0)
                var readIoErr: KNodeSystemException? = null
                try {
                    KNodeJvmIoSupport.readFully(throwingReadable, 4)
                } catch (err: KNodeSystemException) {
                    readIoErr = err
                }
                expect(readIoErr?.code).toBe("EIO")

                var writeIoErr: KNodeSystemException? = null
                try {
                    KNodeJvmIoSupport.writeFully(throwingWritable, KNodeBuffer.from("x"))
                } catch (err: KNodeSystemException) {
                    writeIoErr = err
                }
                expect(writeIoErr?.code).toBe("EIO")

                val xferFile = Files.createTempFile("knode-fail-xfer", ".bin")
                try {
                    Files.write(xferFile, "abc".encodeToByteArray())
                    var xferErr: KNodeSystemException? = null
                    try {
                        FileChannel.open(xferFile, StandardOpenOption.READ).use { fc ->
                            KNodeJvmIoSupport.transferAll(fc, throwingWritable)
                        }
                    } catch (err: KNodeSystemException) {
                        xferErr = err
                    }
                    expect(xferErr?.code).toBe("EIO")
                } finally {
                    Files.deleteIfExists(xferFile)
                }

                // 5. EventLoopHook default selectAndWake() and -1L wake
                val hook = KNodeJvmEventLoopHook(threadNamePrefix = "knode-select-test")
                try {
                    expect(hook.selectAndWake()).toBe(0)
                    hook.scheduleTimer(5L) {}
                    expect(hook.selectAndWake(-1L)).toBe(0)
                } finally {
                    hook.close()
                }

                // 6. FFM downcallHandle with linker options
                if (KNodeJvmFfmLookup.isSupported()) {
                    val ffm = KNodeJvmFfmLookup.open()
                    val absSym = ffm.findSymbol(ffm.defaultLookup, "abs")
                    if (absSym != null) {
                        val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
                        val mlClass = Class.forName("java.lang.foreign.MemoryLayout")
                        val vlClass = Class.forName("java.lang.foreign.ValueLayout")
                        val optClass = Class.forName("java.lang.foreign.Linker\$Option")
                        val critOpt = optClass.methods
                            .firstOrNull { it.name == "critical" && it.parameterCount == 1 }
                            ?.invoke(null, false)
                            ?: optClass.methods
                                .firstOrNull { it.name == "isTrivial" && it.parameterCount == 0 }
                                ?.invoke(null)
                        val jInt = vlClass.getField("JAVA_INT").get(null)
                        val layoutArr = java.lang.reflect.Array.newInstance(mlClass, 1)
                        java.lang.reflect.Array.set(layoutArr, 0, jInt)
                        val desc = fdClass.getMethod("of", mlClass, layoutArr.javaClass).invoke(null, jInt, layoutArr)!!
                        val mh = (if (critOpt != null) {
                            ffm.downcallHandle(absSym, desc, critOpt)
                        } else {
                            ffm.downcallHandle(absSym, desc)
                        }) as MethodHandle
                        expect(mh.invoke(-7) as Int).toBe(7)
                    }
                    expect(ffm.findSymbolInDefaultLookup("definitely_missing_knode_sym_xyz")).toBeNull()
                    ffm.newSharedArena().use { sharedArena ->
                        var missingLibErr: Throwable? = null
                        try {
                            ffm.loadLibraryLookup("definitely_missing_knode_lib_xyz", sharedArena)
                        } catch (err: Throwable) {
                            missingLibErr = err
                        }
                        expect(missingLibErr).toBeNotNull()
                    }
                }
            } finally {
                io.close()
            }
        }
    }
}
