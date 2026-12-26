package com.nexustools.knode.js

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.promise.KNodePromise

actual class Blob private constructor(
    private val state: SystemBlobState
) {
    actual constructor(parts: List<Any>, type: String) : this(
        SystemBlobState.fromParts(parts, type) { it.state.bytes }
    )

    actual val size: Long get() = state.size
    actual val type: String get() = state.type

    actual fun slice(start: Long, end: Long, contentType: String): Blob =
        Blob(state.slice(start, end, contentType))

    actual fun text(): KNodePromise<String> =
        KNodePromise.resolve(state.bytes.decodeToString())

    actual fun arrayBuffer(): KNodePromise<KNodeBuffer> =
        KNodePromise.resolve(KNodeBuffer.wrap(state.bytes.copyOf()))

    actual fun bytes(): KNodePromise<ByteArray> =
        KNodePromise.resolve(state.bytes.copyOf())
}
