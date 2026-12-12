package com.nexustools.knode.modules.zlib

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeZlibConstants
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.promise.KNodePromise

private class MemoryWritable(
    private val failOnEnd: Boolean = false
) : KNodeEventEmitter(), KNodeWritable {
    val chunks = mutableListOf<KNodeBuffer>()
    private var finished = false
    private var disposed = false
    private var written = 0L

    override var highWaterMark: Int = 16384
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val isWritable: Boolean get() = !disposed && !finished
    override val isFinished: Boolean get() = finished
    override val bytesWritten: Long get() = written
    override val isDisposed: Boolean get() = disposed

    override fun write(buffer: KNodeBuffer): Boolean {
        chunks.add(buffer)
        written += buffer.length.toLong()
        return true
    }

    override fun flush(): KNodePromise<Unit> = KNodePromise.resolve(Unit)

    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
        if (failOnEnd) {
            return KNodePromise.reject(KNodeException("sink end failed", code = "ERR_SINK_END"))
        }
        if (finalBuffer != null && finalBuffer.length > 0) {
            write(finalBuffer)
        }
        finished = true
        emit("finish")
        return KNodePromise.resolve(Unit)
    }

    override fun onDrain(listener: () -> Unit): KNodeDisposable =
        subscribe("drain", KNodeEventListener { listener() })

    override fun onFinish(listener: () -> Unit): KNodeDisposable =
        subscribe("finish", KNodeEventListener { listener() })

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            (args.firstOrNull() as? Throwable)?.let(listener)
        })

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { listener() })

    override fun close(): KNodePromise<Unit> {
        dispose()
        return KNodePromise.resolve(Unit)
    }

    override fun dispose() {
        if (!disposed) {
            disposed = true
            finished = true
            emit("close")
        }
    }
}

private inline fun expectThrowsSystemCode(expectedCode: String, block: () -> Unit) {
    var caught: KNodeSystemException? = null
    try {
        block()
    } catch (err: KNodeSystemException) {
        caught = err
    }
    expect(caught).toBeNotNull()
    expect(caught!!.code).toBe(expectedCode)
}

private inline fun expectThrowsExceptionCode(expectedCode: String, block: () -> Unit) {
    var caught: KNodeException? = null
    try {
        block()
    } catch (err: KNodeException) {
        caught = err
    }
    expect(caught).toBeNotNull()
    expect(caught!!.code).toBe(expectedCode)
}

@JestSuite("ZlibExtended")
val zlibExtendedSuite = jestSuite("ZlibExtended") {
    describe("ZlibExtended") {
        it("brotliCodecCoversMultiNibbleMetadataWindowBitsAndErrors") {
            // Large payload (> 65536 bytes) exercises 5-nibble MLEN encoding (nibbleEncoding = 1)
            val large = ByteArray(70000) { i -> (i % 251).toByte() }
            val encoded = BrotliCodec.compressUncompressed(large)
            expect(BrotliCodec.decompress(encoded)).toEqual(large)

            // Empty input fails
            expectThrowsSystemCode("ERR_ZLIB_CORRUPT") {
                BrotliCodec.decompress(ByteArray(0))
            }

            // WBITS=17 (1, 000, 000) + terminating empty meta-block (ISLAST=1, ISEMPTY=1)
            // Bits LSB-first: 1 (1b), 000 (3b), 000 (3b), 1 (1b) -> byte0 = 0b1_000_000_1 = 0x81; byte1 = 1 (ISEMPTY=1) -> 0x01
            expect(BrotliCodec.decompress(byteArrayOf(0x81.toByte(), 0x01))).toEqual(ByteArray(0))

            // WBITS=18 (1, 001): byte0 = 0b0011 = 0x03 (bits 0..3 = 1, 1, 0, 0 -> wait: LSB-first: b0=1, b1..3=001 => 0b0011 = 3; ISLAST=1 b4, ISEMPTY=1 b5 => 0b00110011 = 0x33)
            expect(BrotliCodec.decompress(byteArrayOf(0x33))).toEqual(ByteArray(0))

            // WBITS=10 (1, 000, 010): b0=1, b1..3=000, b4..6=010 => 0b010_000_1 = 0x41; b7=1(ISLAST), next byte b0=1(ISEMPTY) => 0xC1, 0x01
            expect(BrotliCodec.decompress(byteArrayOf(0xC1.toByte(), 0x01))).toEqual(ByteArray(0))

            // Reserved WBITS m=1 (1, 000, 001): b0=1, b1..3=000, b4..6=001 => 0x21
            expect {
                BrotliCodec.decompress(byteArrayOf(0x21, 0x00))
            }.toThrow(KNodeSystemException::class)

            // Metadata block (mnibblesEnc=3, reserved=0, mskipbytes=0, isLast=0) followed by empty last block (0x03)
            // WBITS=16 (0), isLast=0, mnibbles=11, reserved=0, mskipbytes=00 -> bits: 0, 0, 1, 1, 0, 0, 0 (+pad 0) => byte0 = 0x0C
            expect(BrotliCodec.decompress(byteArrayOf(0x0C, 0x03))).toEqual(ByteArray(0))

            // Metadata block with mskipbytes=1 (skip 2 bytes: skipLen = 1 + 1 = 2) and reserved=0, isLast=0
            // bits LSB-first: WBITS=16 (0), isLast=0, mnibbles=11, reserved=0, mskipbytes=01, bit0 of (skipLen-1=1) => 0b1_01_0_11_0_0 = 0xAC
            // Byte1: remaining 7 bits of skipLen-1 (0) + pad (0) => 0x00; Byte2..3: 2 skipped bytes (0xAA, 0xBB); Byte4: empty last block (0x03)
            expect(
                BrotliCodec.decompress(byteArrayOf(0xAC.toByte(), 0x00, 0xAA.toByte(), 0xBB.toByte(), 0x03))
            ).toEqual(ByteArray(0))

            // Metadata block with invalid reserved bit = 1
            // WBITS=16 (0), isLast=0, mnibbles=11, reserved=1 -> bits LSB-first: 0, 0, 1, 1, 1 => 0b11100 = 0x1C
            expect {
                BrotliCodec.decompress(byteArrayOf(0x1C))
            }.toThrow(KNodeSystemException::class)

            // Metadata block with truncated skip bytes (declares 2 skipped bytes, only 1 byte present)
            expect {
                BrotliCodec.decompress(byteArrayOf(0xAC.toByte(), 0x00, 0xAA.toByte()))
            }.toThrow(KNodeSystemException::class)

            // Compressed meta-block (isLast=1, isEmpty=0, mnibbles=0, mlen=0) -> unsupported native libbrotlidec error
            expect {
                BrotliCodec.decompress(byteArrayOf(0x02, 0x00, 0x00, 0x00))
            }.toThrow(KNodeSystemException::class)

            // Non-zero padding bits before uncompressed block payload:
            // WBITS=16 (0), isLast=0, mnibbles=00, mlen-1=0 (16 bits 0), isUncompressed=1, then non-zero padding bits in rest of byte
            // Bits: 0(1) + 0(1) + 00(2) + 16x0 + 1(1) = 21 bits -> byte2 has bits 0..3 = 0, bit4 = 1, bits 5..7 = padding (set to 1 -> 0xF0)
            expect {
                BrotliCodec.decompress(byteArrayOf(0x00, 0x00, 0xF0.toByte(), 0x41))
            }.toThrow(KNodeSystemException::class)

            // Truncated uncompressed payload
            expect {
                BrotliCodec.decompress(byteArrayOf(0x00, 0x00, 0x10))
            }.toThrow(KNodeSystemException::class)

            // Truncated bit stream mid-header
            expect {
                BrotliCodec.decompress(byteArrayOf(0x01))
            }.toThrow(KNodeSystemException::class)
        }

        it("transformStreamFlushWriteEndPauseResumeUnshiftPipeAndErrors") {
            val sample = KNodeBuffer.from("Stream transform payload ".repeat(10))
            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            try {

            // 1. Direct ZlibTransformStream unit behavior: write + flush + end with queued output and pause/resume/unshift/read
            var flushDataChunks = mutableListOf<KNodeBuffer>()
            var drainFired = false
            var finishFired = false
            var endFired = false
            var closeFired = false
            var pauseFired = false
            var resumeFired = false
            var flushErr: Throwable? = null

            val identityStream = ZlibTransformStream(
                asyncProcessor = { buf -> KNodePromise.resolve(buf) },
                initialHighWaterMark = 10
            )
            expect(identityStream.isReadable).toBe(true)
            expect(identityStream.isWritable).toBe(true)
            expect(identityStream.isPaused).toBe(false)
            expect(identityStream.isEnded).toBe(false)
            expect(identityStream.isFinished).toBe(false)
            expect(identityStream.isDisposed).toBe(false)
            identityStream.byteOrder = KNodeByteOrder.BIG_ENDIAN
            expect(identityStream.byteOrder).toBe(KNodeByteOrder.BIG_ENDIAN)

            identityStream.onDrain { drainFired = true }
            identityStream.onFinish { finishFired = true }
            identityStream.onEnd { endFired = true }
            identityStream.onClose { closeFired = true }
            identityStream.subscribe("pause", KNodeEventListener { pauseFired = true })
            identityStream.subscribe("resume", KNodeEventListener { resumeFired = true })

            // Pause before writing so flush() queues output instead of emitting directly
            identityStream.pause()
            expect(identityStream.isPaused).toBe(true)
            expect(pauseFired).toBe(true)

            // Write < highWaterMark returns true, >= highWaterMark returns false
            expect(identityStream.write("hello", KNodeBufferEncoding.UTF8)).toBe(true)
            expect(identityStream.write(KNodeBuffer.from(" world!"))).toBe(false)
            expect(identityStream.bytesWritten).toBe(12L)

            loop.withCurrent {
                identityStream.flush()
                    .thenCompose {
                        // Empty flush returns cleanly
                        identityStream.flush()
                    }
                    .catchError { flushErr = it }
            }
            loop.run()
            expect(flushErr).toBeNull()
            expect(drainFired).toBe(true)
            expect(identityStream.bytesRead).toBe(12L)

            // Unshift + read while paused
            identityStream.unshift(KNodeBuffer.EMPTY) // no-op
            identityStream.unshift(KNodeBuffer.from("PRE:"))
            loop.withCurrent {
                identityStream.read().then { chunk ->
                    expect(chunk?.toString()).toBe("PRE:")
                }
            }
            loop.run()

            // Attach data listener and resume to flush queued chunks
            identityStream.onData { flushDataChunks.add(it) }
            identityStream.resume()
            expect(identityStream.isPaused).toBe(false)
            expect(resumeFired).toBe(true)
            expect(KNodeBuffer.concat(flushDataChunks).toString()).toBe("hello world!")

            // End after flush with no final buffer skips empty processor call cleanly
            loop.withCurrent {
                identityStream.end().catchError { flushErr = it }
            }
            loop.run()
            expect(flushErr).toBeNull()
            expect(finishFired).toBe(true)
            expect(endFired).toBe(true)
            expect(identityStream.isFinished).toBe(true)
            expect(identityStream.isEnded).toBe(true)
            expect(identityStream.isWritable).toBe(false)
            expect(identityStream.isReadable).toBe(false)

            // Writing after end throws ERR_STREAM_WRITE_AFTER_END
            expectThrowsExceptionCode("ERR_STREAM_WRITE_AFTER_END") {
                identityStream.write(KNodeBuffer.from("late"))
            }

            // Flushing after finish rejects with ERR_STREAM_DESTROYED
            var destroyedErr: Throwable? = null
            loop.withCurrent {
                identityStream.flush().catchError { destroyedErr = it }
            }
            loop.run()
            expect((destroyedErr as? KNodeException)?.code).toBe("ERR_STREAM_DESTROYED")

            // Close / dispose idempotency
            loop.withCurrent { identityStream.close() }
            loop.run()
            expect(closeFired).toBe(true)
            expect(identityStream.isDisposed).toBe(true)
            identityStream.dispose() // second call is idempotent

            // Flushing/ending/transforming disposed stream fails with ERR_STREAM_DESTROYED
            var disposedFlushErr: Throwable? = null
            loop.withCurrent {
                identityStream.flush().catchError { disposedFlushErr = it }
            }
            loop.run()
            expect((disposedFlushErr as? KNodeException)?.code).toBe("ERR_STREAM_DESTROYED")
            expect { identityStream.end() }.toThrow(KNodeException::class)
            expect { identityStream.transform(KNodeBuffer.from("x")) }.toThrow(KNodeException::class)
            expect { identityStream.flushTransform() }.toThrow(KNodeException::class)

            // 2. transform() + flushTransform()
            val xform = ZlibTransformStream({ KNodePromise.resolve(KNodeBuffer.from(it.toString().uppercase())) })
            var xformOut: KNodeBuffer? = null
            loop.withCurrent {
                xform.transform(KNodeBuffer.EMPTY).thenCompose { emptyOut ->
                    expect(emptyOut).toBeNull()
                    xform.transform(KNodeBuffer.from("abc"))
                }.thenCompose {
                    xform.flushTransform()
                }.then { res ->
                    xformOut = res
                }
            }
            loop.run()
            expect(xformOut?.toString()).toBe("ABC")

            val emptyFlushXform = ZlibTransformStream({ KNodePromise.resolve(KNodeBuffer.EMPTY) })
            var emptyFlushed: KNodeBuffer? = KNodeBuffer.from("sentinel")
            loop.withCurrent {
                emptyFlushXform.flushTransform().then { emptyFlushed = it }
            }
            loop.run()
            expect(emptyFlushed).toBeNull()

            // 3. Error propagation from flush() and end() and readAll()
            val failingStream = ZlibTransformStream({ KNodePromise.reject(KNodeException("boom", code = "ERR_BOOM")) })
            var emittedErr: Throwable? = null
            var readAllErr: Throwable? = null
            failingStream.onError { emittedErr = it }
            failingStream.write(KNodeBuffer.from("bad"))
            loop.withCurrent {
                failingStream.flush().catchError { }
                failingStream.readAll().catchError {
                    readAllErr = it
                    KNodeBuffer.EMPTY
                }
            }
            loop.run()
            expect((emittedErr as? KNodeException)?.code).toBe("ERR_BOOM")
            expect((readAllErr as? KNodeException)?.code).toBe("ERR_BOOM")

            // readAll() on already-errored stream rejects immediately
            var secondReadErr: Throwable? = null
            loop.withCurrent {
                failingStream.readAll().catchError {
                    secondReadErr = it
                    KNodeBuffer.EMPTY
                }
            }
            loop.run()
            expect((secondReadErr as? KNodeException)?.code).toBe("ERR_BOOM")

            // readAll() on already-ended stream returns buffered data
            val endedStream = ZlibTransformStream({ KNodePromise.resolve(it) })
            var endedReadAll: KNodeBuffer? = null
            loop.withCurrent {
                endedStream.end(KNodeBuffer.from("done")).thenCompose {
                    endedStream.readAll()
                }.then {
                    endedReadAll = it
                }
            }
            loop.run()
            expect(endedReadAll?.toString()).toBe("done")

            // 4. pipe() with endDestination = false and endDestination failure
            val pipeSrc = ZlibTransformStream({ KNodePromise.resolve(it) })
            val openSink = MemoryWritable()
            var pipedBytes = -1L
            loop.withCurrent {
                pipeSrc.pipe(openSink, endDestination = false).then { pipedBytes = it }
                pipeSrc.end(sample)
            }
            loop.run()
            expect(pipedBytes).toBe(sample.length.toLong())
            expect(openSink.isFinished).toBe(false)
            expect(KNodeBuffer.concat(openSink.chunks).toString()).toBe(sample.toString())

            val failEndSrc = ZlibTransformStream({ KNodePromise.resolve(it) })
            val failingSink = MemoryWritable(failOnEnd = true)
            var pipeErr: Throwable? = null
            loop.withCurrent {
                failEndSrc.pipe(failingSink, endDestination = true).catchError {
                    pipeErr = it
                    -1L
                }
                failEndSrc.end(KNodeBuffer.from("x"))
            }
            loop.run()
            expect((pipeErr as? KNodeException)?.code).toBe("ERR_SINK_END")
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
        }

        it("zlibCoversAllFormatsOptionsAsyncStreamsAndCorruptErrors") {
            val sample = KNodeBuffer.from("KNode zlib coverage payload ".repeat(15))
            try {
                KNodeZlib.gzipSync(sample)
            } catch (err: KNodeModuleNotEnabledException) {
                expect(err.moduleId).toBeNotNull()
                return@it
            }

            // Constants sanity
            expect(KNodeZlib.constants.Z_DEFAULT_COMPRESSION).toBe(-1)
            expect(KNodeZlib.constants.Z_NO_COMPRESSION).toBe(0)
            expect(KNodeZlib.constants.Z_BEST_SPEED).toBe(1)
            expect(KNodeZlib.constants.Z_BEST_COMPRESSION).toBe(9)

            // Options: levels, strategies, chunkSize, dictionary
            val optsNoComp = KNodeZlibOptions(
                level = KNodeZlibConstants.Z_NO_COMPRESSION,
                strategy = KNodeZlibConstants.Z_FILTERED,
                chunkSize = 1024
            )
            val gzNoComp = KNodeZlib.gzipSync(sample, optsNoComp)
            expect(KNodeZlib.gunzipSync(gzNoComp).toString()).toBe(sample.toString())

            val optsBest = KNodeZlibOptions(
                level = KNodeZlibConstants.Z_BEST_COMPRESSION,
                strategy = KNodeZlibConstants.Z_HUFFMAN_ONLY
            )
            val dfBest = KNodeZlib.deflateSync(sample, optsBest)
            expect(KNodeZlib.inflateSync(dfBest).toString()).toBe(sample.toString())

            // Preset dictionary deflate/inflate + missing dictionary error
            val dict = KNodeBuffer.from("KNode zlib coverage ")
            val dictOpts = KNodeZlibOptions(dictionary = dict)
            val dfDict = KNodeZlib.deflateSync(sample, dictOpts)
            expect(KNodeZlib.inflateSync(dfDict, dictOpts).toString()).toBe(sample.toString())
            expectThrowsSystemCode("Z_NEED_DICT") {
                KNodeZlib.inflateSync(dfDict)
            }

            // Corrupt streams throw Z_DATA_ERROR / ERR_ZLIB_CORRUPT
            val badBytes = KNodeBuffer.from(byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05))
            expectThrowsSystemCode("Z_DATA_ERROR") { KNodeZlib.gunzipSync(badBytes) }
            expectThrowsSystemCode("Z_DATA_ERROR") { KNodeZlib.inflateSync(badBytes) }
            expectThrowsSystemCode("Z_DATA_ERROR") { KNodeZlib.inflateRawSync(badBytes) }
            expect { KNodeZlib.brotliDecompressSync(badBytes) }.toThrow(KNodeSystemException::class)

            // Async deflate/inflate, deflateRaw/inflateRaw, brotliCompress/brotliDecompress
            val loop = KNodeEventLoop()
            var dfAsync: KNodeBuffer? = null
            var rawAsync: KNodeBuffer? = null
            var brAsync: KNodeBuffer? = null
            var asyncErr: Throwable? = null
            loop.nextTick {
                KNodeZlib.deflate(sample).thenCompose { KNodeZlib.inflate(it) }.then { dfAsync = it }.catchError { asyncErr = it }
                KNodeZlib.deflateRaw(sample).thenCompose { KNodeZlib.inflateRaw(it) }.then { rawAsync = it }.catchError { asyncErr = it }
                KNodeZlib.brotliCompress(sample).thenCompose { KNodeZlib.brotliDecompress(it) }.then { brAsync = it }.catchError { asyncErr = it }
            }
            loop.run()
            asyncErr?.let { throw it }
            expect(dfAsync?.toString()).toBe(sample.toString())
            expect(rawAsync?.toString()).toBe(sample.toString())
            expect(brAsync?.toString()).toBe(sample.toString())

            // Streaming factories for deflate, inflate, deflateRaw, inflateRaw, brotliCompress, brotliDecompress
            // including write + flush + end!
            val streamLoop = KNodeEventLoop()
            var dfStreamOut: KNodeBuffer? = null
            var rawStreamOut: KNodeBuffer? = null
            var brStreamOut: KNodeBuffer? = null
            var gzFlushedOut: KNodeBuffer? = null
            var streamErr: Throwable? = null
            streamLoop.nextTick {
                val dEnc = KNodeZlib.createDeflate()
                val dDec = KNodeZlib.createInflate()
                dDec.readAll().then { dfStreamOut = it }.catchError { streamErr = it }
                dEnc.pipe(dDec)
                dEnc.end(sample)

                val rEnc = KNodeZlib.createDeflateRaw()
                val rDec = KNodeZlib.createInflateRaw()
                rDec.readAll().then { rawStreamOut = it }.catchError { streamErr = it }
                rEnc.pipe(rDec)
                rEnc.end(sample)

                val bEnc = KNodeZlib.createBrotliCompress()
                val bDec = KNodeZlib.createBrotliDecompress()
                bDec.readAll().then { brStreamOut = it }.catchError { streamErr = it }
                bEnc.pipe(bDec)
                bEnc.end(sample)

                // Gzip stream with write + flush + end -> Gunzip stream
                val gzEnc = KNodeZlib.createGzip()
                val gzDec = KNodeZlib.createGunzip()
                gzDec.readAll().then { gzFlushedOut = it }.catchError { streamErr = it }
                gzEnc.pipe(gzDec)
                gzEnc.write(KNodeBuffer.from("part1-"))
                gzEnc.flush().thenCompose {
                    gzEnc.end(KNodeBuffer.from("part2"))
                }.catchError { streamErr = it }
            }
            streamLoop.run()
            streamErr?.let { throw it }
            expect(dfStreamOut?.toString()).toBe(sample.toString())
            expect(rawStreamOut?.toString()).toBe(sample.toString())
            expect(brStreamOut?.toString()).toBe(sample.toString())
            expect(gzFlushedOut?.toString()).toBe("part1-part2")
        }
    }
}
