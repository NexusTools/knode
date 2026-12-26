@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.htmlparser.HtmlParseException
import com.nexustools.knode.htmlparser.HtmlParserStream
import com.nexustools.knode.model.KNodeStreamOptions
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array

/**
 * Node.js-compatible Writable stream wrapper forwarding incremental `Buffer`, `Uint8Array`,
 * `ArrayBuffer`, or `string` chunks (with stateful multi-byte UTF-8 / UTF-16LE boundary decoding)
 * directly into an [JsHtmlParser].
 */
@JsExport
@JsName("HtmlParserStream")
class JsHtmlParserStream(
    handlerOrParser: dynamic,
    options: dynamic = null,
    streamOptions: dynamic = null
) {
    val parser: JsHtmlParser

    @JsExport.Ignore
    val rawStream: HtmlParserStream

    private val defaultEncoding: KNodeBufferEncoding
    private val emitCloseOnFinish: Boolean
    private val listeners = HashMap<String, MutableList<ListenerEntry>>()

    var writable: Boolean = true
        private set
    var writableEnded: Boolean = false
        private set
    var writableFinished: Boolean = false
        private set
    var destroyed: Boolean = false
        private set
    val writableHighWaterMark: Int
    val writableLength: Int = 0
    var bytesWritten: Double = 0.0
        private set
    private var closeEmitted: Boolean = false

    init {
        val effectiveStreamOpts: dynamic
        if (handlerOrParser is JsHtmlParser) {
            parser = handlerOrParser as JsHtmlParser
            effectiveStreamOpts = if (streamOptions != null && streamOptions !== undefined) streamOptions else options
        } else {
            parser = JsHtmlParser(handlerOrParser, options)
            effectiveStreamOpts = streamOptions
        }
        val parsedOpts = parseStreamOptions(effectiveStreamOpts)
        defaultEncoding = parsedOpts.encoding ?: KNodeBufferEncoding.UTF8
        emitCloseOnFinish = parsedOpts.emitClose
        writableHighWaterMark = parsedOpts.highWaterMark
        rawStream = HtmlParserStream(parser.rawParser, parsedOpts)
    }

    /**
     * Writes a chunk (`Buffer`, `Uint8Array`, `ArrayBuffer`, or `string`) to the parser stream.
     * Supports Node.js `Writable.write(chunk[, encoding][, callback])` overloads.
     */
    fun write(
        chunk: dynamic,
        encodingOrCallback: dynamic = null,
        callback: dynamic = null
    ): Boolean {
        val encodingName: String?
        val cb: dynamic
        if (js("typeof encodingOrCallback === 'function'") as Boolean) {
            encodingName = null
            cb = encodingOrCallback
        } else {
            encodingName = encodingOrCallback as? String
            cb = callback
        }

        if (destroyed) {
            val err = JsHtmlParseException("Cannot write after stream destroyed", code = "ERR_STREAM_DESTROYED")
            reportWriteFailure(err, cb)
            return false
        }
        if (writableEnded) {
            val err = JsHtmlParseException("Cannot write after stream end", code = "ERR_STREAM_WRITE_AFTER_END")
            reportWriteFailure(err, cb)
            return false
        }

        val buffer = chunkToBuffer(chunk, encodingName)
        bytesWritten += buffer.length.toDouble()
        try {
            rawStream.decodeAndWriteChunk(buffer)
        } catch (t: Throwable) {
            val err = JsHtmlParseException.fromThrowable(t)
            reportWriteFailure(err, cb)
            return false
        }
        if (js("typeof cb === 'function'") as Boolean) {
            cb()
        }
        return true
    }

    /**
     * Signals end-of-stream (optionally writing a final chunk) and flushes remaining buffered bytes.
     * Supports Node.js `Writable.end([chunk][, encoding][, callback])` overloads.
     */
    fun end(
        chunkOrCallback: dynamic = null,
        encodingOrCallback: dynamic = null,
        callback: dynamic = null
    ): JsHtmlParserStream {
        var finalChunk: dynamic = null
        var finalEncoding: String? = null
        var cb: dynamic = null

        when {
            js("typeof chunkOrCallback === 'function'") as Boolean -> {
                cb = chunkOrCallback
            }
            chunkOrCallback != null && chunkOrCallback !== undefined -> {
                finalChunk = chunkOrCallback
                if (js("typeof encodingOrCallback === 'function'") as Boolean) {
                    cb = encodingOrCallback
                } else {
                    finalEncoding = encodingOrCallback as? String
                    cb = callback
                }
            }
        }

        if (destroyed) {
            if (js("typeof cb === 'function'") as Boolean) {
                cb(JsHtmlParseException("Stream destroyed before finish", code = "ERR_STREAM_DESTROYED"))
            }
            return this
        }

        if (writableEnded) {
            if (js("typeof cb === 'function'") as Boolean) {
                if (writableFinished) {
                    cb()
                } else {
                    once("finish", cb)
                }
            }
            return this
        }

        if (finalChunk != null && finalChunk !== undefined) {
            write(finalChunk, finalEncoding, null)
            if (destroyed) return this
        }

        writableEnded = true
        writable = false

        try {
            rawStream.flushAndEnd()
        } catch (t: Throwable) {
            val err = JsHtmlParseException.fromThrowable(t)
            scheduleMicrotask {
                emit("error", err)
                if (js("typeof cb === 'function'") as Boolean) {
                    cb(err)
                }
                emitCloseIfNeeded()
            }
            return this
        }

        scheduleMicrotask {
            if (!destroyed) {
                writableFinished = true
                emitNoArgs("finish")
                if (js("typeof cb === 'function'") as Boolean) {
                    cb()
                }
                emitCloseIfNeeded()
            }
        }
        return this
    }

    /**
     * Destroys the stream and optionally emits an `'error'` event before `'close'`.
     */
    fun destroy(error: dynamic = null): JsHtmlParserStream {
        if (destroyed) return this
        destroyed = true
        writable = false
        scheduleMicrotask {
            if (error != null && error !== undefined) {
                val mapped = if (error is JsHtmlParseException) {
                    error as JsHtmlParseException
                } else if (error is Throwable) {
                    JsHtmlParseException.fromThrowable(error as Throwable)
                } else {
                    error
                }
                emit("error", mapped)
            }
            emitCloseIfNeeded()
        }
        return this
    }

    fun on(event: String, listener: dynamic): JsHtmlParserStream =
        addListener(event, listener)

    fun addListener(event: String, listener: dynamic): JsHtmlParserStream {
        if (js("typeof listener !== 'function'") as Boolean) {
            throwJsParseError(
                HtmlParseException(
                    "Listener must be a function",
                    code = "ERR_INVALID_ARG_TYPE"
                )
            )
        }
        val list = listeners.getOrPut(event) { mutableListOf() }
        list.add(ListenerEntry(listener = listener, original = listener, once = false))
        return this
    }

    fun once(event: String, listener: dynamic): JsHtmlParserStream {
        if (js("typeof listener !== 'function'") as Boolean) {
            throwJsParseError(
                HtmlParseException(
                    "Listener must be a function",
                    code = "ERR_INVALID_ARG_TYPE"
                )
            )
        }
        val list = listeners.getOrPut(event) { mutableListOf() }
        list.add(ListenerEntry(listener = listener, original = listener, once = true))
        return this
    }

    fun off(event: String, listener: dynamic): JsHtmlParserStream =
        removeListener(event, listener)

    fun removeListener(event: String, listener: dynamic): JsHtmlParserStream {
        val list = listeners[event] ?: return this
        val idx = list.indexOfLast { it.listener === listener || it.original === listener }
        if (idx >= 0) {
            list.removeAt(idx)
        }
        if (list.isEmpty()) {
            listeners.remove(event)
        }
        return this
    }

    fun removeAllListeners(event: String? = null): JsHtmlParserStream {
        if (event == null) {
            listeners.clear()
        } else {
            listeners.remove(event)
        }
        return this
    }

    fun emit(event: String, arg: dynamic): Boolean {
        val list = listeners[event] ?: return false
        if (list.isEmpty()) return false
        val rawArgs: dynamic = js("Array.prototype.slice.call(arguments, 1)")
        val snapshot = list.toTypedArray()
        for (entry in snapshot) {
            if (entry.once) {
                removeListener(event, entry.original)
            }
            entry.listener.apply(this, rawArgs)
        }
        return true
    }

    private fun emitNoArgs(event: String): Boolean {
        val list = listeners[event] ?: return false
        if (list.isEmpty()) return false
        val snapshot = list.toTypedArray()
        for (entry in snapshot) {
            if (entry.once) {
                removeListener(event, entry.original)
            }
            entry.listener.call(this)
        }
        return true
    }

    private fun emitCloseIfNeeded() {
        if (emitCloseOnFinish && !closeEmitted) {
            closeEmitted = true
            emitNoArgs("close")
        }
    }

    private fun reportWriteFailure(err: JsHtmlParseException, cb: dynamic) {
        val hasCb = js("typeof cb === 'function'") as Boolean
        if (hasCb) {
            cb(err)
        }
        val hasErrorListener = listeners["error"]?.isNotEmpty() == true
        if (hasErrorListener) {
            emit("error", err)
        } else if (!hasCb) {
            throwJsParseError(HtmlParseException(err.message, code = err.code))
        }
    }

    private fun chunkToBuffer(chunk: dynamic, encodingName: String?): KNodeBuffer {
        if (chunk is String) {
            val strChunk = chunk as String
            val enc = if (encodingName != null) {
                try {
                    KNodeBufferEncoding.parse(encodingName)
                } catch (t: Throwable) {
                    throwJsParseError(t)
                }
            } else {
                defaultEncoding
            }
            return KNodeBuffer.from(strChunk, enc)
        }
        if (js("chunk instanceof Uint8Array") as Boolean) {
            val u8 = chunk.unsafeCast<Uint8Array>()
            if (u8.byteLength == 0) return KNodeBuffer.EMPTY
            val i8 = Int8Array(u8.buffer, u8.byteOffset, u8.byteLength).unsafeCast<ByteArray>()
            return KNodeBuffer.wrap(i8)
        }
        if (js("chunk instanceof ArrayBuffer") as Boolean) {
            val ab = chunk.unsafeCast<ArrayBuffer>()
            if (ab.byteLength == 0) return KNodeBuffer.EMPTY
            val i8 = Int8Array(ab).unsafeCast<ByteArray>()
            return KNodeBuffer.wrap(i8)
        }
        if (js("ArrayBuffer.isView(chunk)") as Boolean) {
            val i8 = Int8Array(chunk.buffer, chunk.byteOffset, chunk.byteLength).unsafeCast<ByteArray>()
            return if (i8.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.wrap(i8)
        }
        throwJsParseError(
            HtmlParseException(
                "Expected string, Buffer, Uint8Array, or ArrayBuffer chunk",
                code = "ERR_INVALID_ARG_TYPE"
            )
        )
    }

    private class ListenerEntry(
        val listener: dynamic,
        val original: dynamic,
        val once: Boolean
    )
}

private fun parseStreamOptions(streamOptions: dynamic): KNodeStreamOptions {
    if (streamOptions == null || streamOptions === undefined) {
        return KNodeStreamOptions()
    }
    val rawEnc: dynamic = streamOptions.encoding
    val encoding = if (rawEnc is String && (rawEnc as String).isNotBlank()) {
        try {
            KNodeBufferEncoding.parse(rawEnc as String)
        } catch (t: Throwable) {
            throwJsParseError(t)
        }
    } else {
        null
    }
    val rawHwm: dynamic = streamOptions.highWaterMark
    val highWaterMark = if (rawHwm is Number) (rawHwm as Number).toInt() else 16384
    val rawAutoDestroy: dynamic = streamOptions.autoDestroy
    val autoDestroy = if (rawAutoDestroy == null || rawAutoDestroy === undefined) true else js("Boolean(rawAutoDestroy)") as Boolean
    val rawEmitClose: dynamic = streamOptions.emitClose
    val emitClose = if (rawEmitClose == null || rawEmitClose === undefined) true else js("Boolean(rawEmitClose)") as Boolean
    return KNodeStreamOptions(
        highWaterMark = highWaterMark,
        encoding = encoding,
        autoDestroy = autoDestroy,
        emitClose = emitClose
    )
}

private fun scheduleMicrotask(block: () -> Unit) {
    val fn: () -> Unit = block
    js(
        "if (typeof queueMicrotask === 'function') { queueMicrotask(fn); }" +
            "else { Promise.resolve().then(fn); }"
    )
}
