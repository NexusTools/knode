@file:OptIn(ExperimentalForeignApi::class)

package com.nexustools.knode.modules.tls

import com.nexustools.knode.modules.tls.applenw.knode_nw_connection_receive_sync
import com.nexustools.knode.modules.tls.applenw.knode_nw_connection_send_final
import com.nexustools.knode.modules.tls.applenw.knode_nw_connection_send_sync
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import platform.darwin.NSObject

internal actual fun appleNwConnectionReceiveSync(
    connection: NSObject,
    outBuf: ByteArray,
    maxBytes: Int
): AppleNwReceiveResult {
    val cappedMax = maxBytes.coerceAtMost(outBuf.size)
    if (cappedMax <= 0) {
        return AppleNwReceiveResult(0, false, false, false, 0, 0)
    }
    return outBuf.usePinned { pin ->
        knode_nw_connection_receive_sync(connection, pin.addressOf(0), cappedMax).useContents {
            AppleNwReceiveResult(
                bytesRead = bytesRead,
                isComplete = isComplete,
                isFinal = isFinal,
                hasError = hasError,
                errorDomain = errorDomain,
                errorCode = errorCode
            )
        }
    }
}

internal actual fun appleNwConnectionSendSync(
    connection: NSObject,
    data: ByteArray
): AppleNwSendResult {
    if (data.isEmpty()) {
        return AppleNwSendResult(false, 0, 0)
    }
    return data.usePinned { pin ->
        knode_nw_connection_send_sync(connection, pin.addressOf(0), data.size).useContents {
            AppleNwSendResult(
                hasError = hasError,
                errorDomain = errorDomain,
                errorCode = errorCode
            )
        }
    }
}

internal actual fun appleNwConnectionSendFinal(connection: NSObject) {
    knode_nw_connection_send_final(connection)
}
