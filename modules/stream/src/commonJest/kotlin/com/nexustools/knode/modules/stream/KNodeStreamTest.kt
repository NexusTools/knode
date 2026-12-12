package com.nexustools.knode.modules.stream

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeStream")
val knodeStreamSuite = jestSuite("KNodeStream") {
    afterEach {
        KNodeModuleRegistry.clear()
    }

    it("pipeline and transforms operate with backpressure and finished") {
        val upperTransform = object : Transform() {
            override fun transform(chunk: KNodeBuffer): KNodePromise<KNodeBuffer?> =
                KNodePromise.resolve(KNodeBuffer.from(chunk.toString().uppercase()))

            override fun flushTransform(): KNodePromise<KNodeBuffer?> =
                KNodePromise.resolve(KNodeBuffer.from("!"))
        }
        var committed: KNodeBuffer? = null
        val src = KNodeStream.readableFromBuffer(KNodeBuffer.from("hello stream world"))
        val sink = KNodeStream.createMemoryWritable { out ->
            committed = out
            KNodePromise.resolve(Unit)
        }

        KNodeStream.promises.pipeline(src, upperTransform, destination = sink).await()
        expect(committed?.toString()).toBe("HELLO STREAM WORLD!")

        // Test highWaterMark backpressure and drain event
        val slowWrites = mutableListOf<String>()
        val bwWritable = Writable(KNodeStreamOptions(highWaterMark = 5))
        var drained = false
        bwWritable.onDrain { drained = true }
        expect(bwWritable.write("123456", KNodeBufferEncoding.UTF8)).toBe(false)
        bwWritable.flush().await()
        bwWritable.end().then { slowWrites.add("done") }.await()
        expect(drained || bwWritable.isFinished).toBe(true)
        expect(slowWrites).toEqual(listOf("done"))
        expect(bwWritable.bytesWritten).toBe(6L)

        // Test PassThrough & Readable unshift & bytesRead
        val pt = KNodeStream.createPassThrough()
        pt.unshift(KNodeBuffer.from("prefix-"))
        pt.write("body")
        val allPromise = pt.readAll()
        pt.end().await()
        val ptOut = allPromise.await()
        expect(ptOut.toString()).toBe("prefix-body")

        KNodeModuleRegistry.registerProvider(KNodeStreamModuleProvider)
        expect(KNode.stream).toBe(KNodeStream)
        expect(KNode.isModuleLoaded(KNodeModuleId.STREAM)).toBe(true)
    }

    it("Readable pause/resume, on-demand constructRead, read(maxBytes), and error states work") {
        val demandChunks = ArrayDeque(listOf("AA", "BB", "CC"))
        val readable = object : Readable(KNodeStreamOptions(highWaterMark = 10, autoDestroy = false)) {
            override fun constructRead(size: Int) {
                if (demandChunks.isNotEmpty()) {
                    push(KNodeBuffer.from(demandChunks.removeFirst()))
                } else {
                    push(null)
                }
            }
        }

        var pausedCount = 0
        var resumedCount = 0
        readable.on("pause") { pausedCount++ }
        readable.on("resume") { resumedCount++ }

        expect(readable.isPaused).toBe(true)
        val first2 = readable.read(2).await()
        expect(first2?.toString()).toBe("AA")
        readable.resume()
        expect(readable.isPaused).toBe(false)
        expect(resumedCount).toBe(1)
        readable.pause()
        expect(readable.isPaused).toBe(true)
        expect(pausedCount).toBe(1)

        val rest = readable.readAll().await()
        expect(rest.toString()).toBe("BBCC")
        expect(readable.isEnded).toBe(true)
        expect(readable.bytesRead).toBe(6L)
        expect(readable.read(4).await()).toBeNull()

        // Destroy with error rejects pending reads and disallows unshift
        val failingReadable = Readable()
        var errSeen: Throwable? = null
        failingReadable.onError { errSeen = it }
        val pendingRead = failingReadable.read(4)
        failingReadable.destroy(KNodeException("read-destroyed"))
        expect(errSeen?.message).toBe("read-destroyed")
        var readErr: Throwable? = null
        try {
            pendingRead.await()
        } catch (err: Throwable) {
            readErr = err
        }
        expect(readErr?.message).toBe("read-destroyed")
        expect { failingReadable.unshift(KNodeBuffer.from("x")) }.toThrow(KNodeException::class)
    }

    it("WritableState enforces write-after-end, destroy mid-write, and nullSink/readableFromBytes") {
        val bytesStream = KNodeStream.readableFromBytes("byte-src".encodeToByteArray())
        expect(bytesStream.readAll().await().toString()).toBe("byte-src")

        val nullSink = KNodeStream.nullSink()
        nullSink.write("discarded")
        nullSink.end().await()
        expect(nullSink.isFinished).toBe(true)
        expect { nullSink.write("after-end") }.toThrow(KNodeException::class)

        // Fail mid-write rejects flush and end promises
        val pendingCommit = KNodePromise.withResolvers<Unit>()
        val midFail = object : Writable(KNodeStreamOptions(autoDestroy = false)) {
            override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> = pendingCommit.promise
        }
        var writeErr: Throwable? = null
        midFail.onError { writeErr = it }
        midFail.write("chunk1")
        val flushPromise = midFail.flush()
        val endPromise = midFail.end()
        pendingCommit.reject(KNodeException("mid-write-boom"))

        var flushCaught: Throwable? = null
        try {
            flushPromise.await()
        } catch (err: Throwable) {
            flushCaught = err
        }
        var endCaught: Throwable? = null
        try {
            endPromise.await()
        } catch (err: Throwable) {
            endCaught = err
        }
        expect(writeErr?.message).toBe("mid-write-boom")
        expect(flushCaught?.message).toBe("mid-write-boom")
        expect(endCaught?.message).toBe("mid-write-boom")
    }

    it("Duplex allowHalfOpen and finished handle half-open, premature close, and already-ended streams") {
        // allowHalfOpen = false automatically ends readable side on finish
        val closedHalf = Duplex(KNodeStreamOptions(autoDestroy = false), allowHalfOpen = false)
        var ended = false
        closedHalf.onEnd { ended = true }
        closedHalf.end().await()
        expect(closedHalf.isFinished).toBe(true)
        expect(ended).toBe(true)
        KNodeStream.promises.finished(closedHalf).await()

        // allowHalfOpen = true keeps readable open after writable finishes until EOF pushed
        val halfOpen = Duplex(KNodeStreamOptions(autoDestroy = false), allowHalfOpen = true)
        halfOpen.end().await()
        expect(halfOpen.isFinished).toBe(true)
        expect(halfOpen.isEnded).toBe(false)
        val finPromise = KNodeStream.finished(halfOpen)
        halfOpen.push(null)
        finPromise.await()
        expect(halfOpen.isEnded).toBe(true)

        // Premature close rejects finished
        val premature = Writable(KNodeStreamOptions(autoDestroy = false))
        val prematureFin = KNodeStream.finished(premature)
        premature.close().await()
        var prematureErr: Throwable? = null
        try {
            prematureFin.await()
        } catch (err: Throwable) {
            prematureErr = err
        }
        expect(prematureErr?.message).toBe("Premature close")
    }

    it("pipeline propagates upstream readable errors, rejects returned promise, and destroys all stages") {
        val source = Readable(KNodeStreamOptions(autoDestroy = false))
        val pass = PassThrough(KNodeStreamOptions(autoDestroy = false))
        val sink = KNodeStream.createMemoryWritable(KNodeStreamOptions(autoDestroy = false))

        val pipePromise = KNodeStream.pipeline(source, pass, destination = sink)
        source.destroy(KNodeException("upstream-boom", code = "ERR_TEST_UPSTREAM"))

        var caught: Throwable? = null
        try {
            pipePromise.await()
        } catch (err: Throwable) {
            caught = err
        }

        expect(caught).toBeNotNull()
        expect(caught?.message).toBe("upstream-boom")
        expect(source.isDisposed).toBe(true)
        expect(pass.isDisposed).toBe(true)
        expect(sink.isDisposed).toBe(true)
    }

    it("pipeline propagates transform errors, rejects returned promise, and destroys upstream and downstream streams") {
        val source = Readable(KNodeStreamOptions(autoDestroy = false))
        val failingTransform = object : Transform(KNodeStreamOptions(autoDestroy = false)) {
            override fun transform(chunk: KNodeBuffer): KNodePromise<KNodeBuffer?> =
                KNodePromise.reject(KNodeException("transform-boom", code = "ERR_TEST_TRANSFORM"))
        }
        val sink = KNodeStream.createMemoryWritable(KNodeStreamOptions(autoDestroy = false))

        val pipePromise = KNodeStream.pipeline(source, failingTransform, destination = sink)
        source.push(KNodeBuffer.from("chunk"))

        var caught: Throwable? = null
        try {
            pipePromise.await()
        } catch (err: Throwable) {
            caught = err
        }

        expect(caught).toBeNotNull()
        expect(caught?.message).toBe("transform-boom")
        expect(source.isDisposed).toBe(true)
        expect(failingTransform.isDisposed).toBe(true)
        expect(sink.isDisposed).toBe(true)
    }

    it("pipeline propagates destination writable errors and destroys upstream streams") {
        val source = Readable(KNodeStreamOptions(autoDestroy = false))
        val pass = PassThrough(KNodeStreamOptions(autoDestroy = false))
        val failingSink = object : Writable(KNodeStreamOptions(autoDestroy = false)) {
            override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> =
                KNodePromise.reject(KNodeException("sink-boom", code = "ERR_TEST_SINK"))
        }

        val pipePromise = KNodeStream.pipeline(source, pass, destination = failingSink)
        source.push(KNodeBuffer.from("chunk"))

        var caught: Throwable? = null
        try {
            pipePromise.await()
        } catch (err: Throwable) {
            caught = err
        }

        expect(caught).toBeNotNull()
        expect(caught?.message).toBe("sink-boom")
        expect(source.isDisposed).toBe(true)
        expect(pass.isDisposed).toBe(true)
        expect(failingSink.isDisposed).toBe(true)
    }
}
