package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeReadable

/**
 * Incoming HTTP request or response readable stream.
 */
interface KNodeHttpIncomingMessage : KNodeReadable {
    val httpVersion: String
    val headers: Map<String, String>
    val rawHeaders: List<String>
    val method: String?
    val url: String?
    val statusCode: Int?
    val statusMessage: String?
    val complete: Boolean
}
