package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeWritable

/**
 * Server-side HTTP response writable stream.
 */
interface KNodeHttpServerResponse : KNodeWritable {
    var statusCode: Int
    var statusMessage: String
    val headersSent: Boolean

    fun setHeader(name: String, value: String)
    fun getHeader(name: String): String?
    fun removeHeader(name: String)
    fun writeHead(statusCode: Int, statusMessage: String? = null, headers: Map<String, String> = emptyMap())
}
