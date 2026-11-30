package com.nexustools.knode.jvm

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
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
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KNodeJvmStreamsAndBackendTest {
    @Test
    fun consoleReadableSupportsReadUnshiftPipeListenersAndErrors() {
        val io = KNodeIoDispatcher(maxWorkers = 2)
        val loop = KNodeEventLoop()
        try {
            val stream = ByteArrayInputStream("hello-world".encodeToByteArray())
            val readable = KNodeJvmConsoleReadable(stream, io)
            assertTrue(readable.isReadable)
            assertFalse(readable.isPaused)
            assertFalse(readable.isEnded)
            assertEquals(0L, readable.bytesRead)
            readable.byteOrder = KNodeByteOrder.BIG_ENDIAN
            assertEquals(KNodeByteOrder.BIG_ENDIAN, readable.byteOrder)

            readable.pause()
            assertTrue(readable.isPaused)
            readable.resume()
            assertFalse(readable.isPaused)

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
            assertNull(emptyRead)
            assertEquals("PRE:", first?.toString())
            assertEquals("hello-world", rest?.toString())
            assertTrue(ended)
            assertTrue(readable.isEnded)
            assertFalse(readable.isReadable)
            assertEquals(11L, readable.bytesRead)
            assertEquals(listOf("hello-world"), dataChunks)

            dDisp.dispose()
            eDisp.dispose()
            errDisp.dispose()
            loop.nextTick { readable.close() }
            loop.run()
            assertTrue(closed)
            assertTrue(readable.isDisposed)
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
            assertEquals(9L, pipedCount)
            assertEquals("pipe-data", sink1Out.toString())
            assertTrue(sink1.isFinished)

            val src2 = KNodeJvmConsoleReadable(ByteArrayInputStream("more".encodeToByteArray()), io)
            val sink2Out = ByteArrayOutputStream()
            val sink2 = KNodeJvmConsoleWritable(sink2Out)
            var piped2 = -1L
            pipeLoop.nextTick {
                src2.pipe(sink2, endDestination = false).then { piped2 = it }
            }
            pipeLoop.run()
            assertEquals(4L, piped2)
            assertFalse(sink2.isFinished)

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
            assertEquals("EIO", (readErr as? KNodeSystemException)?.code)
            assertEquals("EIO", (readAllErr as? KNodeSystemException)?.code)
        } finally {
            io.close()
        }
    }

    @Test
    fun consoleWritableHandlesWritesFlushEndDisposeAndIoErrors() {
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
        assertTrue(writable.isWritable)
        assertFalse(writable.isFinished)
        assertEquals(0L, writable.bytesWritten)

        var drains = 0
        var finishes = 0
        var closes = 0
        writable.onDrain { drains++ }
        writable.onFinish { finishes++ }
        writable.onClose { closes++ }

        assertTrue(writable.write(KNodeBuffer.EMPTY))
        assertTrue(writable.write(KNodeBuffer.from("abc")))
        assertEquals(3L, writable.bytesWritten)

        val loop = KNodeEventLoop()
        loop.nextTick {
            writable.flush()
            writable.end(KNodeBuffer.from("def"))
            writable.end(null) // idempotent finish notification
        }
        loop.run()
        assertEquals(1, drains)
        assertEquals(1, finishes)
        assertEquals("abcdef", out.toString())
        assertTrue(writable.isFinished)
        assertFalse(writable.isWritable)

        val pipeErr = assertFailsWith<KNodeSystemException> {
            writable.write(KNodeBuffer.from("after-end"))
        }
        assertEquals("EPIPE", pipeErr.code)

        loop.nextTick { writable.close() }
        loop.run()
        assertTrue(streamClosed)
        assertEquals(1, closes)
        assertTrue(writable.isDisposed)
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
        assertFailsWith<KNodeSystemException> { badWritable.write(KNodeBuffer.from("x")) }
        var flushErr: Throwable? = null
        var endErr: Throwable? = null
        loop.nextTick {
            badWritable.flush().catchError { flushErr = it }
            badWritable.end(null).catchError { endErr = it }
        }
        loop.run()
        assertEquals("EIO", (flushErr as? KNodeSystemException)?.code)
        assertEquals("EIO", (endErr as? KNodeSystemException)?.code)
        assertFailsWith<KNodeSystemException> { badWritable.dispose() }
        assertEquals(4, errCount)
    }

    @Test
    fun processBackendIoSupportEventLoopHookAndFfmLookupWorkThoroughly() {
        val backend = KNodeJvmProcessBackend(initialArgs = listOf("app", "--arg"))
        assertEquals(listOf("app", "--arg"), backend.argv)
        assertTrue(backend.pid > 0)
        assertTrue(backend.ppid >= 0)
        assertTrue(backend.platform.isNotBlank())
        assertTrue(backend.arch.isNotBlank())
        assertTrue(backend.execPath.isNotBlank())
        assertTrue(backend.execArgv.size >= 0)
        assertTrue(backend.hrtimeNanos() > 0L)
        assertTrue(backend.memoryUsage().rss > 0L)

        backend.setEnv("KNODE_JVM_BACKEND_KEY", "val")
        assertEquals("val", backend.getEnv("KNODE_JVM_BACKEND_KEY"))
        assertEquals("val", backend.envSnapshot()["KNODE_JVM_BACKEND_KEY"])
        backend.unsetEnv("KNODE_JVM_BACKEND_KEY")
        assertNull(backend.getEnv("KNODE_JVM_BACKEND_KEY"))

        val originalCwd = backend.cwd()
        val tempDir = Files.createTempDirectory("knode-jvm-test").toFile()
        val tempFile = Files.createTempFile(tempDir.toPath(), "notadir", ".txt").toFile()
        try {
            assertFailsWith<KNodeSystemException> { backend.chdir("") }
            assertFailsWith<KNodeSystemException> { backend.chdir(tempFile.absolutePath) }
            backend.chdir(tempDir.absolutePath)
            assertEquals(tempDir.canonicalPath, backend.cwd())
        } finally {
            backend.chdir(originalCwd)
            tempFile.delete()
            tempDir.delete()
        }

        assertTrue(backend.kill(backend.pid, "0"))
        assertFailsWith<KNodeSystemException> { backend.kill(-1, "0") }
        assertFailsWith<KNodeSystemException> { backend.kill(999_999_999, "0") }

        // IoSupport edge cases + FileChannel.transferTo
        assertEquals(KNodeBuffer.EMPTY, KNodeJvmIoSupport.fromNioByteBuffer(ByteBuffer.allocate(0)))
        assertEquals(0, KNodeJvmIoSupport.writeFully(KNodeJvmIoSupport.openPipe().sink().also { it.close() }, KNodeBuffer.EMPTY))
        val closedPipe = KNodeJvmIoSupport.openPipe()
        closedPipe.sink().close()
        closedPipe.source().close()
        assertEquals(KNodeBuffer.EMPTY, KNodeJvmIoSupport.readFully(closedPipe.source(), 0))
        assertFailsWith<KNodeSystemException> { KNodeJvmIoSupport.readFully(closedPipe.source(), 4) }
        assertFailsWith<KNodeSystemException> { KNodeJvmIoSupport.writeFully(closedPipe.sink(), KNodeBuffer.from("x")) }

        KNodeJvmIoSupport.openSelector().close()
        KNodeJvmIoSupport.openDatagramChannel().close()

        val xferFile = Files.createTempFile("knode-xfer", ".bin")
        try {
            Files.write(xferFile, "transfer-payload".encodeToByteArray())
            val p = KNodeJvmIoSupport.openPipe()
            FileChannel.open(xferFile, StandardOpenOption.READ).use { fc ->
                val transferred = KNodeJvmIoSupport.transferAll(fc, p.sink())
                assertEquals(16L, transferred)
            }
            p.sink().close()
            assertEquals("transfer-payload", KNodeJvmIoSupport.readFully(p.source(), 16).toString())
            p.source().close()
        } finally {
            Files.deleteIfExists(xferFile)
        }

        // EventLoopHook selectAndWake & close
        val hook = KNodeJvmEventLoopHook(threadNamePrefix = "knode-test-hook")
        assertFalse(hook.isClosed)
        assertTrue(hook.currentTimeMillis() > 0L)
        assertTrue(hook.monotonicNanos() > 0L)
        assertEquals(0, hook.selectAndWake(0L))
        assertEquals(0, hook.selectAndWake(2L))
        hook.wakeUp()
        assertEquals(0, hook.selectAndWake(50L))
        val fut = hook.scheduleTimer(1L) {}
        fut.get()
        hook.close()
        assertTrue(hook.isClosed)
        hook.close() // idempotent
        assertEquals(0, hook.selectAndWake(10L))

        // FFM lookup
        if (KNodeJvmFfmLookup.isSupported()) {
            val ffm = KNodeJvmFfmLookup.open()
            assertNotNull(ffm.findSymbolInDefaultLookup("strlen"))
            assertNull(ffm.findSymbolInDefaultLookup("__knode_definitely_missing_symbol__"))
            ffm.newConfinedArena().use { arena ->
                assertFailsWith<Throwable> {
                    ffm.loadLibraryLookup("nonexistent_knode_lib_xyz_999", arena)
                }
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
                    assertEquals(42, res)
                }
            }
        } else {
            assertFailsWith<KNodeUnsupportedCapabilityException> { KNodeJvmFfmLookup.open() }
            assertFalse(KNodeJvmIoSupport.isFfmSupported())
            assertFailsWith<KNodeUnsupportedCapabilityException> { KNodeJvmIoSupport.openFfmLookup() }
        }
    }

    @Test
    fun jvmIoSupportCoversUnixDomainSocketsDatagramFamiliesBuffersAndTransferErrors() {
        // Sliced KNodeBuffer <-> NIO ByteBuffer round-trip
        val slice = KNodeBuffer.from("0123456789").subarray(2, 7)
        val nioSlice = KNodeJvmIoSupport.toNioByteBuffer(slice)
        assertEquals(5, nioSlice.remaining())
        nioSlice.position(1)
        assertEquals("3456", KNodeJvmIoSupport.fromNioByteBuffer(nioSlice).toString())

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
                    assertEquals(0L, KNodeJvmIoSupport.transferAll(fc, emptyPipe.sink()))
                }
            } finally {
                emptyPipe.sink().close()
                emptyPipe.source().close()
            }

            val closedSinkPipe = KNodeJvmIoSupport.openPipe()
            closedSinkPipe.sink().close()
            closedSinkPipe.source().close()
            FileChannel.open(nonEmptyFile, StandardOpenOption.READ).use { fc ->
                assertEquals("EIO", assertFailsWith<KNodeSystemException> {
                    KNodeJvmIoSupport.transferAll(fc, closedSinkPipe.sink())
                }.code)
            }
        } finally {
            Files.deleteIfExists(emptyFile)
            Files.deleteIfExists(nonEmptyFile)
        }

        // FFM bridge shortcuts on KNodeJvmIoSupport
        assertEquals(KNodeJvmFfmLookup.isSupported(), KNodeJvmIoSupport.isFfmSupported())
        if (KNodeJvmIoSupport.isFfmSupported()) {
            assertNotNull(KNodeJvmIoSupport.openFfmLookup())
        }

        // UNIX domain socket support & round-trip / unsupported capability handling
        val tempSockPath = Files.createTempDirectory("knode-uds").resolve("test.sock").toAbsolutePath()
        try {
            if (KNodeJvmIoSupport.isUnixDomainSocketSupported()) {
                val addr = KNodeJvmIoSupport.createUnixDomainSocketAddress(tempSockPath.toString())
                assertNotNull(addr)
                KNodeJvmIoSupport.openUnixServerSocketChannel(tempSockPath.toString()).use { server ->
                    KNodeJvmIoSupport.openUnixSocketChannel(tempSockPath.toString()).use { client ->
                        server.accept().use { accepted ->
                            assertEquals(3, KNodeJvmIoSupport.writeFully(client, KNodeBuffer.from("uds")))
                            client.shutdownOutput()
                            assertEquals("uds", KNodeJvmIoSupport.readFully(accepted, 8).toString())
                        }
                    }
                }
                assertFailsWith<KNodeSystemException> {
                    KNodeJvmIoSupport.openUnixSocketChannel(tempSockPath.parent.resolve("missing.sock").toString())
                }
                assertFailsWith<KNodeSystemException> {
                    KNodeJvmIoSupport.openUnixServerSocketChannel(tempSockPath.parent.resolve("missing-dir").resolve("s.sock").toString())
                }
            } else {
                assertFailsWith<KNodeUnsupportedCapabilityException> {
                    KNodeJvmIoSupport.createUnixDomainSocketAddress(tempSockPath.toString())
                }
                assertFailsWith<KNodeUnsupportedCapabilityException> {
                    KNodeJvmIoSupport.openUnixSocketChannel(null)
                }
                assertFailsWith<KNodeUnsupportedCapabilityException> {
                    KNodeJvmIoSupport.openUnixServerSocketChannel(null)
                }
            }
        } finally {
            Files.deleteIfExists(tempSockPath)
            Files.deleteIfExists(tempSockPath.parent)
        }
    }
}
