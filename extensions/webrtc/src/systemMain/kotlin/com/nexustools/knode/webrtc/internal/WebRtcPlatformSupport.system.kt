package com.nexustools.knode.webrtc.internal

import com.nexustools.knode.modules.crypto.KNodeCryptoModuleProvider
import com.nexustools.knode.modules.dgram.KNodeDgramModuleProvider
import com.nexustools.knode.modules.tls.KNodeTlsModuleProvider
import com.nexustools.knode.runtime.KNodeModuleRegistry

internal actual fun ensureWebRtcKNodeModulesRegistered() {
    if (!KNodeModuleRegistry.isRegistered(KNodeCryptoModuleProvider.moduleId)) {
        KNodeModuleRegistry.registerProvider(KNodeCryptoModuleProvider)
    }
    if (!KNodeModuleRegistry.isRegistered(KNodeDgramModuleProvider.moduleId)) {
        KNodeModuleRegistry.registerProvider(KNodeDgramModuleProvider)
    }
    if (!KNodeModuleRegistry.isRegistered(KNodeTlsModuleProvider.moduleId)) {
        KNodeModuleRegistry.registerProvider(KNodeTlsModuleProvider)
    }
}
