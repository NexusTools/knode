package com.nexustools.knode.websockets.common

/**
 * RFC 7692 `permessage-deflate` stateful compressor/decompressor supporting
 * client and server context takeover rules, window bits, and compression thresholds.
 */
class WsPerMessageDeflate(
    val config: WsDeflateConfig,
    val isServer: Boolean
) {
    private val compressWindowBits: Int =
        if (isServer) config.serverMaxWindowBits else config.clientMaxWindowBits
    private val decompressWindowBits: Int =
        if (isServer) config.clientMaxWindowBits else config.serverMaxWindowBits

    private val compressNoContextTakeover: Boolean =
        if (isServer) config.serverNoContextTakeover else config.clientNoContextTakeover
    private val decompressNoContextTakeover: Boolean =
        if (isServer) config.clientNoContextTakeover else config.serverNoContextTakeover

    private val compressorEngine = WsDeflateStreamEngine(
        options = config.toZlibOptions(compressWindowBits),
        maxWindowBits = compressWindowBits
    )
    private val decompressorEngine = WsDeflateStreamEngine(
        options = config.toZlibOptions(decompressWindowBits),
        maxWindowBits = decompressWindowBits
    )

    private var closed = false

    fun shouldCompress(payloadSize: Int): Boolean =
        config.enabled && payloadSize >= config.thresholdBytes

    /**
     * Compresses a complete message payload and removes the trailing RFC 7692 `0x00 0x00 0xFF 0xFF`
     * sync-flush marker.
     */
    fun compress(payload: ByteArray): ByteArray {
        ensureOpen()
        val deflated = compressorEngine.deflateSyncFlush(payload, compressNoContextTakeover)
        return stripFlushTail(deflated)
    }

    /**
     * Appends the RFC 7692 `0x00 0x00 0xFF 0xFF` sync-flush marker and decompresses the message payload,
     * enforcing [WsDeflateConfig.maxDecompressedBytes].
     */
    fun decompress(compressedPayload: ByteArray): ByteArray {
        ensureOpen()
        val withTail = appendFlushTail(compressedPayload)
        return decompressorEngine.inflateSyncFlush(
            input = withTail,
            maxOutputBytes = config.maxDecompressedBytes,
            noContextTakeover = decompressNoContextTakeover
        )
    }

    fun close() {
        if (!closed) {
            closed = true
            compressorEngine.close()
            decompressorEngine.close()
        }
    }

    private fun ensureOpen() {
        if (closed) {
            throw WsException(
                message = "WsPerMessageDeflate instance is already closed",
                code = "ERR_WS_DEFLATE_CLOSED"
            )
        }
    }

    companion object {
        const val EXTENSION_NAME: String = "permessage-deflate"
        private val SYNC_FLUSH_TAIL = byteArrayOf(0x00, 0x00, 0xFF.toByte(), 0xFF.toByte())

        fun stripFlushTail(data: ByteArray): ByteArray {
            if (data.size >= 4 &&
                data[data.size - 4] == 0x00.toByte() &&
                data[data.size - 3] == 0x00.toByte() &&
                data[data.size - 2] == 0xFF.toByte() &&
                data[data.size - 1] == 0xFF.toByte()
            ) {
                return data.copyOf(data.size - 4)
            }
            return data
        }

        fun appendFlushTail(data: ByteArray): ByteArray {
            val out = ByteArray(data.size + 4)
            data.copyInto(out)
            SYNC_FLUSH_TAIL.copyInto(out, destinationOffset = data.size)
            return out
        }
    }
}
