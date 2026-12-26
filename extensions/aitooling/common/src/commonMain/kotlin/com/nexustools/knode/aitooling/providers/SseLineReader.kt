package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.io.KNodeDisposable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel

/**
 * Shared incremental UTF-8 SSE line reader with [KNodeAbortSignal] cancellation support.
 */
object SseLineReader {
    private const val LF_BYTE: Byte = 0x0A
    private const val CR_BYTE: Byte = 0x0D

    private sealed class StreamEvent {
        class Chunk(val bytes: ByteArray) : StreamEvent()
        data object End : StreamEvent()
        data object Aborted : StreamEvent()
        class Error(val error: Throwable) : StreamEvent()
    }

    suspend fun readErrorBody(response: KNodeFetchResponse): String = try {
        response.text().await().trim()
    } catch (err: Throwable) {
        if (err is CancellationException) throw err
        KNodeModuleAccess.logger.warn("Failed to read SSE error response body:", err.message ?: err.toString())
        ""
    }

    /**
     * Reads UTF-8 lines incrementally from [response], keeping incomplete lines buffered across
     * chunk boundaries and aborting cleanly when [signal] triggers.
     *
     * Returning `false` from [onLine] stops reading early (for example on `data: [DONE]`).
     */
    suspend fun streamLines(
        response: KNodeFetchResponse,
        signal: KNodeAbortSignal? = null,
        onLine: suspend (String) -> Boolean
    ) {
        if (signal?.aborted == true) return

        val bodyStream = response.body
        if (bodyStream == null) {
            val text = response.text().await()
            emitFullTextLines(text, signal, onLine)
            return
        }

        val channel = Channel<StreamEvent>(Channel.UNLIMITED)
        var dataDisp: KNodeDisposable? = null
        var endDisp: KNodeDisposable? = null
        var errDisp: KNodeDisposable? = null
        var closeDisp: KNodeDisposable? = null
        var abortDisp: KNodeDisposable? = null
        var endedNormally = false

        try {
            if (signal != null) {
                abortDisp = signal.addAbortListener {
                    channel.trySend(StreamEvent.Aborted)
                    channel.close()
                }
                if (signal.aborted) {
                    return
                }
            }

            endDisp = bodyStream.onEnd {
                channel.trySend(StreamEvent.End)
                channel.close()
            }
            closeDisp = bodyStream.onClose {
                channel.trySend(StreamEvent.End)
                channel.close()
            }
            errDisp = bodyStream.onError { err ->
                channel.trySend(StreamEvent.Error(err))
                channel.close()
            }
            dataDisp = bodyStream.onData { chunk ->
                if (chunk.length > 0) {
                    channel.trySend(StreamEvent.Chunk(chunk.toByteArray()))
                }
            }

            if (bodyStream.isEnded) {
                channel.trySend(StreamEvent.End)
                channel.close()
            } else {
                bodyStream.resume()
            }

            var lineBuffer = ByteArray(4096)
            var lineBufferLen = 0

            for (event in channel) {
                when (event) {
                    is StreamEvent.Chunk -> {
                        val incoming = event.bytes
                        if (lineBufferLen + incoming.size > lineBuffer.size) {
                            var newCap = lineBuffer.size * 2
                            while (newCap < lineBufferLen + incoming.size) {
                                newCap *= 2
                            }
                            lineBuffer = lineBuffer.copyOf(newCap)
                        }
                        incoming.copyInto(lineBuffer, destinationOffset = lineBufferLen)
                        lineBufferLen += incoming.size

                        var lineStart = 0
                        var idx = 0
                        var keepGoing = true
                        while (idx < lineBufferLen) {
                            if (lineBuffer[idx] == LF_BYTE) {
                                val lineEnd = if (idx > lineStart && lineBuffer[idx - 1] == CR_BYTE) idx - 1 else idx
                                val line = lineBuffer.decodeToString(lineStart, lineEnd)
                                lineStart = idx + 1
                                if (!onLine(line)) {
                                    keepGoing = false
                                    break
                                }
                            }
                            idx++
                        }

                        if (!keepGoing) {
                            endedNormally = true
                            break
                        }

                        if (lineStart > 0) {
                            val remaining = lineBufferLen - lineStart
                            if (remaining > 0) {
                                lineBuffer.copyInto(
                                    destination = lineBuffer,
                                    destinationOffset = 0,
                                    startIndex = lineStart,
                                    endIndex = lineBufferLen
                                )
                            }
                            lineBufferLen = remaining
                        }
                    }

                    is StreamEvent.End -> {
                        if (lineBufferLen > 0) {
                            val lineEnd = if (lineBuffer[lineBufferLen - 1] == CR_BYTE) lineBufferLen - 1 else lineBufferLen
                            val trailing = lineBuffer.decodeToString(0, lineEnd)
                            lineBufferLen = 0
                            onLine(trailing).also { _ -> }
                        }
                        endedNormally = true
                        break
                    }

                    is StreamEvent.Aborted -> {
                        return
                    }

                    is StreamEvent.Error -> {
                        if (signal?.aborted == true) {
                            return
                        }
                        throw event.error
                    }
                }
            }
        } finally {
            abortDisp?.dispose()
            dataDisp?.dispose()
            endDisp?.dispose()
            errDisp?.dispose()
            closeDisp?.dispose()
            channel.close()
            if (!endedNormally) {
                try {
                    bodyStream.dispose()
                } catch (disposeErr: Throwable) {
                    if (disposeErr is CancellationException) throw disposeErr
                    KNodeModuleAccess.logger.warn("Failed to dispose aborted SSE body stream:", disposeErr.message ?: disposeErr.toString())
                }
            }
        }
    }

    private suspend fun emitFullTextLines(
        text: String,
        signal: KNodeAbortSignal?,
        onLine: suspend (String) -> Boolean
    ) {
        if (text.isEmpty()) return
        var start = 0
        var idx = 0
        while (idx < text.length) {
            if (signal?.aborted == true) return
            if (text[idx] == '\n') {
                val end = if (idx > start && text[idx - 1] == '\r') idx - 1 else idx
                if (!onLine(text.substring(start, end))) return
                start = idx + 1
            }
            idx++
        }
        if (start < text.length && signal?.aborted != true) {
            val end = if (text[text.length - 1] == '\r') text.length - 1 else text.length
            onLine(text.substring(start, end)).also { _ -> }
        }
    }
}
