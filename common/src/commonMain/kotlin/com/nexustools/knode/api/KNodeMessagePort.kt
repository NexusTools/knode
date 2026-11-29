package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable

/**
 * Bidirectional messaging endpoint for `worker_threads`.
 */
interface KNodeMessagePort : KNodeDisposable {
    fun postMessage(value: Any?)
    fun start()
    fun close()
    fun ref(): KNodeMessagePort
    fun unref(): KNodeMessagePort
    fun onMessage(listener: (Any?) -> Unit): KNodeDisposable
    fun onClose(listener: () -> Unit): KNodeDisposable
}
