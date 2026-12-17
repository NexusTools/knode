package com.nexustools.knode.modules.tls

import platform.darwin.NSObject

internal data class AppleNwReceiveResult(
    val bytesRead: Int,
    val isComplete: Boolean,
    val isFinal: Boolean,
    val hasError: Boolean,
    val errorDomain: Int,
    val errorCode: Int
)

internal data class AppleNwSendResult(
    val hasError: Boolean,
    val errorDomain: Int,
    val errorCode: Int
)

internal expect fun appleNwConnectionReceiveSync(
    connection: NSObject,
    outBuf: ByteArray,
    maxBytes: Int
): AppleNwReceiveResult

internal expect fun appleNwConnectionSendSync(
    connection: NSObject,
    data: ByteArray
): AppleNwSendResult

internal expect fun appleNwConnectionSendFinal(connection: NSObject)
