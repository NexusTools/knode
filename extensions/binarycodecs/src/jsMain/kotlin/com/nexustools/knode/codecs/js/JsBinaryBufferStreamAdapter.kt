@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.codecs.js

import com.nexustools.knode.codecs.BinaryBufferStreamAdapter
import com.nexustools.knode.codecs.ByteBuffer
import com.nexustools.knode.codecs.ByteOrder
import com.nexustools.knode.codecs.ReadableByteBuffer
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise

@JsExport
@JsName("BinaryBufferStreamAdapter")
class JsBinaryBufferStreamAdapter private constructor() {
    companion object {
        @JsStatic
        fun toReadable(source: dynamic, chunkSize: Int = 65536): dynamic {
            val reader: ReadableByteBuffer = when (source) {
                is JsReadableByteBuffer -> (source as JsReadableByteBuffer).raw
                is ReadableByteBuffer -> source as ReadableByteBuffer
                is JsByteBuffer -> {
                    val buf = (source as JsByteBuffer).raw
                    ReadableByteBuffer(buf, buf.position, buf.byteOrder)
                }
                is ByteBuffer -> {
                    val buf = source as ByteBuffer
                    ReadableByteBuffer(buf, buf.position, buf.byteOrder)
                }
                else -> ReadableByteBuffer(JsBinaryCodecsBridge.coerceToByteArray(source), ByteOrder.LITTLE_ENDIAN)
            }
            val effectiveChunk = chunkSize.coerceAtLeast(1)
            val streamMod = JsBinaryCodecsBridge.loadNodeStreamModule()
            val readableCtor = streamMod.Readable
            val opts: dynamic = js("({})")
            var streamRef: dynamic = null
            opts.read = { size: dynamic ->
                if (!reader.hasRemaining) {
                    streamRef.push(null)
                } else {
                    val req = if (JsBinaryCodecsBridge.jsTypeOf(size) == "number" && (size as Int) > 0) {
                        minOf(size, effectiveChunk)
                    } else {
                        effectiveChunk
                    }
                    val count = minOf(req, reader.remaining)
                    val chunk = JsBinaryCodecsBridge.byteArrayToUint8ArrayView(reader.nextBytes(count))
                    streamRef.push(chunk)
                    if (!reader.hasRemaining) {
                        streamRef.push(null)
                    }
                }
            }
            streamRef = jsNewStream(readableCtor, opts)
            return streamRef
        }

        @JsStatic
        fun toWritable(target: dynamic): dynamic {
            val streamMod = JsBinaryCodecsBridge.loadNodeStreamModule()
            val writableCtor = streamMod.Writable
            val opts: dynamic = js("({})")
            opts.write = { chunk: dynamic, encoding: dynamic, callback: dynamic ->
                try {
                    val bytes = if (JsBinaryCodecsBridge.jsTypeOf(chunk) == "string") {
                        val enc = if (JsBinaryCodecsBridge.jsTypeOf(encoding) == "string") encoding as String else "utf8"
                        ByteBuffer.encodeString(chunk as String, enc)
                    } else {
                        JsBinaryCodecsBridge.coerceToByteArray(chunk)
                    }
                    when (target) {
                        is JsWritableByteBuffer -> (target as JsWritableByteBuffer).raw.writeBytes(bytes)
                        is JsByteBuffer -> writeIntoByteBuffer((target as JsByteBuffer).raw, bytes)
                        is ByteBuffer -> writeIntoByteBuffer(target as ByteBuffer, bytes)
                        else -> throw IllegalArgumentException("Expected WritableByteBuffer or ByteBuffer target")
                    }
                    callback()
                } catch (t: Throwable) {
                    callback(t)
                }
            }
            return jsNewStream(writableCtor, opts)
        }

        @JsStatic
        fun readAllByteBuffer(
            readable: dynamic,
            byteOrder: JsByteOrder = JsByteOrder.LITTLE_ENDIAN
        ): Promise<JsByteBuffer> {
            if (readable is KNodeReadable) {
                return JsBinaryCodecsBridge.toJsPromise(
                    BinaryBufferStreamAdapter.readAllByteBufferPromise(readable as KNodeReadable, byteOrder.toCommon())
                ) { buf -> JsByteBuffer(buf) }
            }
            if (readable == null || readable === undefined || !JsBinaryCodecsBridge.jsHasFunction(readable, "on")) {
                return Promise.reject(IllegalArgumentException("Expected a Node.js Readable stream"))
            }
            return readAllNodeReadable(readable, byteOrder.toCommon()).then { buf -> JsByteBuffer(buf) }
        }

        @JsStatic
        fun readAllReader(
            readable: dynamic,
            byteOrder: JsByteOrder = JsByteOrder.LITTLE_ENDIAN
        ): Promise<JsReadableByteBuffer> =
            readAllByteBuffer(readable, byteOrder).then { buf -> JsReadableByteBuffer(buf, byteOrder) }

        @JsStatic
        fun writeByteBuffer(
            writable: dynamic,
            buffer: JsByteBuffer,
            endStream: Boolean = false
        ): Promise<Unit> {
            if (writable is KNodeWritable) {
                return JsBinaryCodecsBridge.toJsPromise(
                    BinaryBufferStreamAdapter.writeByteBufferPromise(writable as KNodeWritable, buffer.raw, endStream)
                ) {}
            }
            val slice = buffer.remainingUint8Array()
            buffer.position = buffer.limit
            return writeNodeWritable(writable, slice, endStream)
        }

        @JsStatic
        fun writeFrom(
            writable: dynamic,
            writer: JsWritableByteBuffer,
            endStream: Boolean = false
        ): Promise<Unit> {
            if (writable is KNodeWritable) {
                return JsBinaryCodecsBridge.toJsPromise(
                    BinaryBufferStreamAdapter.writeFromPromise(writable as KNodeWritable, writer.raw, endStream)
                ) {}
            }
            return writeNodeWritable(writable, writer.toUint8Array(), endStream)
        }

        @JsExport.Ignore
        internal fun readAllNodeBytes(readable: dynamic): Promise<ByteArray> =
            readAllNodeReadable(readable, ByteOrder.BIG_ENDIAN).then { it.toByteArray() }

        @JsExport.Ignore
        internal fun writeNodeBytes(writable: dynamic, bytes: ByteArray, endStream: Boolean): Promise<Unit> =
            writeNodeWritable(writable, JsBinaryCodecsBridge.byteArrayToUint8ArrayView(bytes), endStream)

        private fun writeIntoByteBuffer(buffer: ByteBuffer, bytes: ByteArray) {
            if (bytes.isEmpty()) return
            val requiredLimit = buffer.position + bytes.size
            if (requiredLimit > buffer.capacity) {
                buffer.ensureCapacity(requiredLimit)
            }
            if (requiredLimit > buffer.limit) {
                buffer.limit = requiredLimit
            }
            buffer.put(bytes, 0, bytes.size)
        }

        private fun readAllNodeReadable(readable: dynamic, byteOrder: ByteOrder): Promise<ByteBuffer> =
            Promise { resolve, reject ->
                if (readable.readableEnded == true && (readable.readableLength == null || (readable.readableLength as Int) == 0)) {
                    resolve(ByteBuffer.allocate(0, byteOrder))
                    return@Promise
                }
                val chunks = ArrayList<ByteArray>()
                var total = 0
                var settled = false
                lateinit var onData: (dynamic) -> Unit
                lateinit var onEnd: () -> Unit
                lateinit var onError: (dynamic) -> Unit

                fun cleanup() {
                    if (JsBinaryCodecsBridge.jsHasFunction(readable, "off")) {
                        readable.off("data", onData)
                        readable.off("end", onEnd)
                        readable.off("error", onError)
                    } else if (JsBinaryCodecsBridge.jsHasFunction(readable, "removeListener")) {
                        readable.removeListener("data", onData)
                        readable.removeListener("end", onEnd)
                        readable.removeListener("error", onError)
                    }
                }

                onData = { chunk: dynamic ->
                    if (!settled) {
                        val bytes = if (JsBinaryCodecsBridge.jsTypeOf(chunk) == "string") {
                            (chunk as String).encodeToByteArray()
                        } else {
                            JsBinaryCodecsBridge.coerceToByteArray(chunk)
                        }
                        if (bytes.isNotEmpty()) {
                            chunks.add(bytes)
                            total += bytes.size
                        }
                    }
                }
                onEnd = {
                    if (!settled) {
                        settled = true
                        cleanup()
                        val merged = ByteArray(total)
                        var offset = 0
                        for (c in chunks) {
                            c.copyInto(merged, destinationOffset = offset)
                            offset += c.size
                        }
                        resolve(ByteBuffer.wrap(merged, byteOrder = byteOrder))
                    }
                }
                onError = { err: dynamic ->
                    if (!settled) {
                        settled = true
                        cleanup()
                        val t = if (err is Throwable) err else IllegalStateException(err?.toString() ?: "Stream error")
                        reject(t)
                    }
                }

                readable.on("data", onData)
                readable.on("end", onEnd)
                readable.on("error", onError)
            }

        private fun writeNodeWritable(writable: dynamic, chunk: Uint8Array, endStream: Boolean): Promise<Unit> {
            if (writable == null || writable === undefined || !JsBinaryCodecsBridge.jsHasFunction(writable, "write")) {
                return Promise.reject(IllegalArgumentException("Expected a Node.js Writable stream"))
            }
            return Promise { resolve, reject ->
                var settled = false
                lateinit var onError: (dynamic) -> Unit

                fun cleanup() {
                    if (JsBinaryCodecsBridge.jsHasFunction(writable, "off")) {
                        writable.off("error", onError)
                    } else if (JsBinaryCodecsBridge.jsHasFunction(writable, "removeListener")) {
                        writable.removeListener("error", onError)
                    }
                }

                onError = { err: dynamic ->
                    if (!settled) {
                        settled = true
                        cleanup()
                        val t = if (err is Throwable) err else IllegalStateException(err?.toString() ?: "Stream write error")
                        reject(t)
                    }
                }

                if (JsBinaryCodecsBridge.jsHasFunction(writable, "on")) {
                    writable.on("error", onError)
                }

                val doneCb: (dynamic) -> Unit = { err: dynamic ->
                    if (!settled) {
                        settled = true
                        cleanup()
                        if (err != null && err !== undefined) {
                            val t = if (err is Throwable) err else IllegalStateException(err.toString())
                            reject(t)
                        } else {
                            resolve(Unit)
                        }
                    }
                }

                if (endStream) {
                    if (chunk.byteLength > 0) {
                        writable.end(chunk, doneCb)
                    } else {
                        writable.end(doneCb)
                    }
                } else if (chunk.byteLength == 0) {
                    settled = true
                    cleanup()
                    resolve(Unit)
                } else {
                    writable.write(chunk, doneCb)
                }
            }
        }

        private fun jsNewStream(ctor: dynamic, opts: dynamic): dynamic = js("new ctor(opts)")
    }
}
