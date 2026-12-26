package com.nexustools.knode.js

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.promise.KNodePromise

/**
 * W3C File API `Blob` built-in class.
 */
expect class Blob(parts: List<Any> = emptyList(), type: String = "") {
    val size: Long
    val type: String

    fun slice(start: Long = 0L, end: Long = size, contentType: String = ""): Blob

    fun text(): KNodePromise<String>

    fun arrayBuffer(): KNodePromise<KNodeBuffer>

    fun bytes(): KNodePromise<ByteArray>
}
