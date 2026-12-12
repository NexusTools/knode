package com.nexustools.knode.system

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.system.io.KNodeIoDispatcher
import com.nexustools.knode.system.loop.KNodeSystemEventLoopDriver
import com.nexustools.knode.system.zlib.KNodeZlibCodec
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.Inflater

@JestSuite("SystemJvm")
val systemJvmSuite = jestSuite("SystemJvm") {
    describe("SystemJvm") {
        it("ioDispatcherSuspendRunAndSystemDriverAwaitWakeUpWork") {
            val dispatcher = KNodeIoDispatcher(maxWorkers = 2)
            val result = dispatcher.run {
                "worker-${Thread.currentThread().name}"
            }
            expect(result.startsWith("worker-")).toBe(true)
            expect(dispatcher.activeTasks).toBe(0)
            expect(dispatcher.completedTasks).toBeGreaterThanOrEqual(1L)

            dispatcher.close()
            expect.suspending {
                dispatcher.run { 1 }
            }.rejects.toThrow(KNodeException::class)

            val driver = KNodeSystemEventLoopDriver()
            expect(driver.awaitWakeUp(0L)).toBe(false)
            expect(driver.awaitWakeUp(2L)).toBe(false)
            driver.wakeUp()
            expect(driver.awaitWakeUp(-1L)).toBe(true)
        }

        it("zlibCodecInteroperatesWithJdkDeflaterInflaterAndDynamicHuffman") {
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

            expect(KNodeZlibCodec.inflate(jdkZlibOut.toByteArray())).toEqual(payload)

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
            expect(jdkInflated.toByteArray()).toEqual(payload)

            // JDK GZIPOutputStream <-> KNodeZlibCodec.gunzip / gzip <-> GZIPInputStream
            val jdkGz = ByteArrayOutputStream().apply {
                GZIPOutputStream(this).use { it.write(payload) }
            }.toByteArray()
            expect(KNodeZlibCodec.gunzip(jdkGz)).toEqual(payload)

            val knodeGz = KNodeZlibCodec.gzip(payload)
            val roundTripped = GZIPInputStream(knodeGz.inputStream()).use { it.readBytes() }
            expect(roundTripped).toEqual(payload)
        }
    }
}
