package com.nexustools.knode.modules.dgram

import com.nexustools.knode.api.KNodeDgramModule
import com.nexustools.knode.api.KNodeDgramSocket
import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramSocketType

internal class BasePlatformDgramModule(
    internal val backend: DgramPlatformBackend
) : KNodeDgramModule {
    override fun createSocket(type: KNodeDgramSocketType, options: KNodeDgramOptions): KNodeDgramSocket =
        DgramSocket(backend, type, options)
}
