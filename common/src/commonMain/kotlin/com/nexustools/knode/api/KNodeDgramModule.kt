package com.nexustools.knode.api

import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:dgram` module contract for UDP datagram sockets.
 */
interface KNodeDgramModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.DGRAM

    fun createSocket(
        type: KNodeDgramSocketType,
        options: KNodeDgramOptions = KNodeDgramOptions(type = type)
    ): KNodeDgramSocket
}
