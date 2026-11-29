package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeWritable

/**
 * Outgoing HTTP client request writable stream.
 */
interface KNodeHttpClientRequest : KNodeWritable {
    fun setHeader(name: String, value: String)
    fun getHeader(name: String): String?
    fun removeHeader(name: String)
    fun setTimeout(timeoutMs: Long, callback: (() -> Unit)? = null)
    fun abort()
    fun onResponse(listener: (KNodeHttpIncomingMessage) -> Unit): KNodeDisposable
    fun onTimeout(listener: () -> Unit): KNodeDisposable
}
