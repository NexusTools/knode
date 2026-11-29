package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.api.KNodeMessageChannel
import com.nexustools.knode.api.KNodeMessagePort
import com.nexustools.knode.loop.KNodeEventLoop

/**
 * Connected pair of [MessagePort] instances implementing [KNodeMessageChannel].
 */
class MessageChannel(
    loop1: KNodeEventLoop = KNodeEventLoop.current(),
    loop2: KNodeEventLoop = loop1
) : KNodeMessageChannel {
    private val impl1 = MessagePort(loop1)
    private val impl2 = MessagePort(loop2)

    override val port1: KNodeMessagePort = impl1
    override val port2: KNodeMessagePort = impl2

    init {
        impl1.bindPeer(impl2)
        impl2.bindPeer(impl1)
    }

    override val isDisposed: Boolean
        get() = port1.isDisposed && port2.isDisposed

    override fun dispose() {
        port1.dispose()
        port2.dispose()
    }
}
