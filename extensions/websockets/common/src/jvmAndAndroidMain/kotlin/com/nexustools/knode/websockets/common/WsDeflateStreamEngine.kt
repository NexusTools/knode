package com.nexustools.knode.websockets.common

import com.nexustools.knode.model.KNodeZlibOptions
import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

internal actual class WsDeflateStreamEngine actual constructor(
    private val options: KNodeZlibOptions,
    private val maxWindowBits: Int
) {
    private val deflater = Deflater(options.level.coerceIn(-1, 9), true)
    private val inflater = Inflater(true)

    actual fun deflateSyncFlush(input: ByteArray, noContextTakeover: Boolean): ByteArray {
        val out = ByteArrayOutputStream(maxOf(input.size, 32))
        val chunk = ByteArray(8192)
        deflater.setInput(input)
        while (true) {
            val count = deflater.deflate(chunk, 0, chunk.size, Deflater.SYNC_FLUSH)
            if (count > 0) {
                out.write(chunk, 0, count)
            }
            if (count < chunk.size && deflater.needsInput()) {
                break
            }
        }
        if (noContextTakeover) {
            deflater.reset()
        }
        return out.toByteArray()
    }

    actual fun inflateSyncFlush(
        input: ByteArray,
        maxOutputBytes: Long,
        noContextTakeover: Boolean
    ): ByteArray {
        val out = ByteArrayOutputStream(maxOf(input.size * 2, 64))
        val chunk = ByteArray(8192)
        var totalOut = 0L
        inflater.setInput(input)
        try {
            while (!inflater.needsInput() && !inflater.finished()) {
                val count = inflater.inflate(chunk, 0, chunk.size)
                if (count > 0) {
                    totalOut += count.toLong()
                    if (totalOut > maxOutputBytes) {
                        throw WsException(
                            message = "Decompressed WebSocket message exceeds max allowed size of $maxOutputBytes bytes",
                            closeCode = WsCloseCode.MESSAGE_TOO_BIG.code,
                            code = "ERR_WS_MESSAGE_TOO_BIG"
                        )
                    }
                    out.write(chunk, 0, count)
                } else {
                    if (inflater.needsDictionary()) {
                        throw WsException(
                            message = "Compressed WebSocket stream unexpectedly requested a preset dictionary",
                            closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                            code = "ERR_WS_DEFLATE_DICT"
                        )
                    }
                    if (inflater.needsInput() || inflater.finished()) {
                        break
                    }
                }
            }
        } catch (ex: DataFormatException) {
            inflater.reset()
            throw WsException(
                message = "Failed to inflate compressed WebSocket frame: ${ex.message}",
                closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                code = "ERR_WS_DEFLATE_CORRUPT",
                cause = ex
            )
        }
        if (noContextTakeover || inflater.finished()) {
            inflater.reset()
        }
        return out.toByteArray()
    }

    actual fun resetDeflater() {
        deflater.reset()
    }

    actual fun resetInflater() {
        inflater.reset()
    }

    actual fun close() {
        deflater.end()
        inflater.end()
    }
}
