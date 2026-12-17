package com.nexustools.knode.webrtc.internal

import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.crypto.KNodeCryptoModuleProvider
import com.nexustools.knode.modules.dgram.KNodeDgramModuleProvider
import com.nexustools.knode.modules.dns.KNodeDnsModuleProvider
import com.nexustools.knode.modules.os.KNodeOsModuleProvider
import com.nexustools.knode.modules.tls.KNodeTlsModuleProvider
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.webrtc.RtcCertificate
import com.nexustools.knode.webrtc.RtcConfiguration

internal actual fun ensureWebRtcKNodeModulesRegistered() {
    if (!KNodeModuleRegistry.isRegistered(KNodeCryptoModuleProvider.moduleId)) {
        KNodeModuleRegistry.registerProvider(KNodeCryptoModuleProvider)
    }
    if (!KNodeModuleRegistry.isRegistered(KNodeDgramModuleProvider.moduleId)) {
        KNodeModuleRegistry.registerProvider(KNodeDgramModuleProvider)
    }
    if (!KNodeModuleRegistry.isRegistered(KNodeDnsModuleProvider.moduleId)) {
        KNodeModuleRegistry.registerProvider(KNodeDnsModuleProvider)
    }
    if (!KNodeModuleRegistry.isRegistered(KNodeOsModuleProvider.moduleId)) {
        KNodeModuleRegistry.registerProvider(KNodeOsModuleProvider)
    }
    if (!KNodeModuleRegistry.isRegistered(KNodeTlsModuleProvider.moduleId)) {
        KNodeModuleRegistry.registerProvider(KNodeTlsModuleProvider)
    }
}

internal actual fun webRtcRandomUuid(): String {
    ensureWebRtcKNodeModulesRegistered()
    return KNodeCrypto.randomUUID()
}

internal actual fun webRtcCreateBrowserPeerDriver(
    configuration: RtcConfiguration,
    listener: WebRtcBrowserPeerListener
): WebRtcBrowserPeerDriver? = null

internal actual suspend fun webRtcGenerateBrowserCertificate(
    algorithm: String,
    namedCurve: String
): RtcCertificate? = null
