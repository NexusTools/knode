package com.nexustools.knode.websockets.common

import com.nexustools.knode.model.KNodeZlibOptions

internal actual class WsDeflateStreamEngine actual constructor(
    private val options: KNodeZlibOptions,
    private val maxWindowBits: Int
) {
    private val engine = WsPureDeflateEngine(
        maxWindowBits = maxWindowBits,
        level = if (options.level < 0) 6 else options.level
    )

    actual fun deflateSyncFlush(input: ByteArray, noContextTakeover: Boolean): ByteArray =
        engine.compressSyncFlush(input, noContextTakeover)

    actual fun inflateSyncFlush(
        input: ByteArray,
        maxOutputBytes: Long,
        noContextTakeover: Boolean
    ): ByteArray = engine.decompressSyncFlush(input, maxOutputBytes, noContextTakeover)

    actual fun resetDeflater() {
        engine.resetCompressor()
    }

    actual fun resetInflater() {
        engine.resetDecompressor()
    }

    actual fun close() {
        engine.resetCompressor()
        engine.resetDecompressor()
    }
}
