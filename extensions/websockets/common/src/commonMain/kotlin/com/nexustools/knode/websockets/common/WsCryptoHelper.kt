package com.nexustools.knode.websockets.common

import com.nexustools.knode.buffer.KNodeBuffer

internal expect object WsCryptoHelper {
    fun sha1(input: ByteArray): KNodeBuffer
    fun randomBytes(size: Int): KNodeBuffer
}
