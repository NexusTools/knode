package com.nexustools.knode.modules.dgram

import com.nexustools.knode.api.KNodeDgramModule
import com.nexustools.knode.api.KNodeDgramSocket
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * Built-in `node:dgram` module delegating to the registered JS/Wasm platform implementation.
 */
actual object KNodeDgram : KNodeDgramModule {
    private inline fun target(): KNodeDgramModule {
        val resolved = KNodeModuleRegistry.getFastOrLoad(KNodeModuleId.DGRAM) as KNodeDgramModule
        if (resolved === this) throw KNodeUnsupportedCapabilityException("dgram")
        return resolved
    }

    override fun createSocket(type: KNodeDgramSocketType, options: KNodeDgramOptions): KNodeDgramSocket =
        target().createSocket(type, options)
}
