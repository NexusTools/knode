package com.nexustools.knode.websockets.common

import com.nexustools.knode.model.KNodeZlibConstants
import com.nexustools.knode.model.KNodeZlibOptions

/**
 * Configuration parameters for RFC 7692 `permessage-deflate` WebSocket compression.
 */
data class WsDeflateConfig(
    val enabled: Boolean = false,
    val thresholdBytes: Int = 1024,
    val serverNoContextTakeover: Boolean = false,
    val clientNoContextTakeover: Boolean = false,
    val serverMaxWindowBits: Int = 15,
    val clientMaxWindowBits: Int = 15,
    val level: Int = KNodeZlibConstants.Z_DEFAULT_COMPRESSION,
    val memLevel: Int = 8,
    val maxDecompressedBytes: Long = WsFrameParser.DEFAULT_MAX_PAYLOAD_BYTES
) {
    init {
        if (serverMaxWindowBits !in 8..15) {
            throw WsException(
                message = "serverMaxWindowBits must be between 8 and 15, got $serverMaxWindowBits",
                code = "ERR_WS_INVALID_DEFLATE_CONFIG"
            )
        }
        if (clientMaxWindowBits !in 8..15) {
            throw WsException(
                message = "clientMaxWindowBits must be between 8 and 15, got $clientMaxWindowBits",
                code = "ERR_WS_INVALID_DEFLATE_CONFIG"
            )
        }
    }

    fun toZlibOptions(windowBits: Int = 15): KNodeZlibOptions =
        KNodeZlibOptions(
            flush = KNodeZlibConstants.Z_SYNC_FLUSH,
            finishFlush = KNodeZlibConstants.Z_SYNC_FLUSH,
            windowBits = windowBits.coerceIn(8, 15),
            level = level,
            memLevel = memLevel.coerceIn(1, 9)
        )
}
