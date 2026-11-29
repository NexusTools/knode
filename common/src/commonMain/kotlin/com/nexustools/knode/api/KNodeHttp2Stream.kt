package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.promise.KNodePromise

/**
 * Multiplexed HTTP/2 stream extending [KNodeDuplex].
 */
interface KNodeHttp2Stream : KNodeDuplex {
    val streamId: Int
    val closed: Boolean
    val destroyed: Boolean

    fun sendTrailers(headers: Map<String, String>)
    fun closeStream(code: Int = 0): KNodePromise<Unit>
    fun onResponseHeaders(listener: (headers: Map<String, String>, flags: Int) -> Unit): KNodeDisposable
    fun onTrailers(listener: (headers: Map<String, String>) -> Unit): KNodeDisposable
}
