package com.nexustools.knode.modules.dgram

import com.nexustools.knode.api.KNodeDgramModule
import com.nexustools.knode.api.KNodeDgramSocket
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

internal object JsDelegatingDgramModule : KNodeDgramModule {
    override fun createSocket(type: KNodeDgramSocketType, options: KNodeDgramOptions): KNodeDgramSocket {
        val loaded = KNodeModuleRegistry.getOrLoad(KNodeModuleId.DGRAM)
        if (loaded === this || loaded === KNodeDgram) {
            throw KNodeUnsupportedCapabilityException(
                capability = "dgram",
                message = "node:dgram UDP sockets require a registered Node.js runtime backend"
            )
        }
        return (loaded as KNodeDgramModule).createSocket(type, options)
    }
}
