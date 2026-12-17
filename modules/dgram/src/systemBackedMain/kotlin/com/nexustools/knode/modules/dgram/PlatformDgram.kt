package com.nexustools.knode.modules.dgram

import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramSocketType

internal expect object PlatformDgram {
    fun openSocket(type: KNodeDgramSocketType, options: KNodeDgramOptions): DgramSocketHandle
}
