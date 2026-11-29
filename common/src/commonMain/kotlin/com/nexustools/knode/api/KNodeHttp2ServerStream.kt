package com.nexustools.knode.api

import com.nexustools.knode.promise.KNodePromise

/**
 * Server-side HTTP/2 stream supporting response headers and server push.
 */
interface KNodeHttp2ServerStream : KNodeHttp2Stream {
    fun respond(headers: Map<String, String>, endStream: Boolean = false)
    fun pushStream(headers: Map<String, String>): KNodePromise<KNodeHttp2ServerStream>
}
