package com.nexustools.knode.api

/**
 * Client-side HTTP/2 session returned by `http2.connect`.
 */
interface KNodeHttp2ClientSession : KNodeHttp2Session {
    fun request(headers: Map<String, String>, endStream: Boolean = false): KNodeHttp2Stream
}
