package com.nexustools.knode.system

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.system.io.KNodeIoDispatcher
import com.nexustools.knode.system.loop.KNodeSystemEventLoopDriver
import com.nexustools.knode.system.zlib.KNodeZlibCodec
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.Inflater
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SystemJvmTest {
    @Test
    fun ioDispatcherSuspendRunAndSystemDriverAwaitWakeUpWork(): Unit = runBlocking {
        val dispatcher = KNodeIoDispatcher(maxWorkers = 2)
        val result = dispatcher.run {
            "worker-${Thread.currentThread().name}"
        }
        assertTrue(result.startsWith("worker-"))
        assertEquals(0, dispatcher.activeTasks)
        assertTrue(dispatcher.completedTasks >= 1L)

        dispatcher.close()
        assertFailsWith<KNodeException> {
            dispatcher.run { 1 }
        }

        val driver = KNodeSystemEventLoopDriver()
        assertFalse(driver.awaitWakeUp(0L))
        assertFalse(driver.awaitWakeUp(2L))
        driver.wakeUp()
        assertTrue(driver.awaitWakeUp(-1L))
    }

    @Test
    fun zlibCodecInteroperatesWithJdkDeflaterInflaterAndDynamicHuffman() {
        val payload = buildString {
            repeat(80) { i ->
                append("dynamic-huffman-interop-row-").append(i).append(':').append('A' + (i % 26)).append('\n')
            }
        }.encodeToByteArray()

        // JDK Deflater emits dynamic Huffman blocks (BTYPE=2) -> exercise KNodeZlibCodec dynamic tree decoder
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(payload)
        deflater.finish()
        val jdkZlibOut = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            jdkZlibOut.write(buf, 0, n)
        }
        deflater.end()

        assertContentEquals(payload, KNodeZlibCodec.inflate(jdkZlibOut.toByteArray()))

        // KNodeZlibCodec -> JDK Inflater
        val knodeZlib = KNodeZlibCodec.deflate(payload, level = 6)
        val inflater = Inflater()
        inflater.setInput(knodeZlib)
        val jdkInflated = ByteArrayOutputStream()
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n == 0 && inflater.needsInput()) break
            jdkInflated.write(buf, 0, n)
        }
        inflater.end()
        assertContentEquals(payload, jdkInflated.toByteArray())

        // JDK GZIPOutputStream <-> KNodeZlibCodec.gunzip / gzip <-> GZIPInputStream
        val jdkGz = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { it.write(payload) }
        }.toByteArray()
        assertContentEquals(payload, KNodeZlibCodec.gunzip(jdkGz))

        val knodeGz = KNodeZlibCodec.gzip(payload)
        val roundTripped = GZIPInputStream(knodeGz.inputStream()).use { it.readBytes() }
        assertContentEquals(payload, roundTripped)
    }
}
