package com.nexustools.knode.api

/**
 * WHATWG `TransformStream` pairing a readable and writable web stream.
 */
interface KNodeWebTransformStream {
    val readable: KNodeWebReadableStream
    val writable: KNodeWebWritableStream
}
