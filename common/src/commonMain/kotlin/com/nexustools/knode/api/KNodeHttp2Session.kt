package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeHttp2Settings
import com.nexustools.knode.promise.KNodePromise

/**
 * Base HTTP/2 multiplexed connection session.
 */
interface KNodeHttp2Session : KNodeDisposable {
    val closed: Boolean
    val destroyed: Boolean
    val remoteSettings: KNodeHttp2Settings
    val localSettings: KNodeHttp2Settings

    fun settings(settings: KNodeHttp2Settings)
    fun ping(): KNodePromise<Long>
    fun goaway(code: Int = 0, lastStreamId: Int = 0)
    fun close(): KNodePromise<Unit>
    fun destroy(error: Throwable? = null, code: Int = 0)
    fun onError(listener: (Throwable) -> Unit): KNodeDisposable
    fun onClose(listener: () -> Unit): KNodeDisposable
}
