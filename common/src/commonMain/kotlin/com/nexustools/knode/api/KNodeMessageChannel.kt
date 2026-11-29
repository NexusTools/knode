package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable

/**
 * Connected pair of [KNodeMessagePort] endpoints created by `worker_threads.createMessageChannel`.
 */
interface KNodeMessageChannel : KNodeDisposable {
    val port1: KNodeMessagePort
    val port2: KNodeMessagePort
}
