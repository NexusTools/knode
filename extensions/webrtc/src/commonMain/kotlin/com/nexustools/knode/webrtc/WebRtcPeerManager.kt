package com.nexustools.knode.webrtc

import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.webrtc.internal.DtlsCertificateGenerator
import com.nexustools.knode.webrtc.internal.ensureWebRtcKNodeModulesRegistered
import com.nexustools.knode.webrtc.internal.webRtcGenerateBrowserCertificate

/**
 * Thread-safe manager tracking active [RtcPeerConnection] instances and generating DTLS X.509
 * certificates via `knode:crypto` or browser WebRTC APIs.
 */
class WebRtcPeerManager {
    private val lock = KNodePlatformLock()
    private val peers = LinkedHashMap<String, RtcPeerConnection>()

    fun createPeerConnection(configuration: RtcConfiguration = RtcConfiguration()): RtcPeerConnection {
        ensureWebRtcKNodeModulesRegistered()
        val pc = RtcPeerConnection(configuration)
        pc.onInternalClosed = {
            lock.withLock {
                if (peers[pc.id] === pc) {
                    peers.remove(pc.id)
                }
            }
        }
        lock.withLock {
            peers[pc.id] = pc
        }
        return pc
    }

    fun getPeerConnection(id: String): RtcPeerConnection? = lock.withLock { peers[id] }

    fun closePeerConnection(id: String): Boolean {
        val removed = lock.withLock { peers.remove(id) } ?: return false
        removed.close()
        return true
    }

    fun closeAll() {
        val snapshot = lock.withLock {
            val list = peers.values.toList()
            peers.clear()
            list
        }
        for (pc in snapshot) {
            pc.close()
        }
    }

    fun activePeerCount(): Int = lock.withLock { peers.size }

    fun generateCertificateSync(
        algorithm: String = "ECDSA",
        namedCurve: String = "P-256"
    ): RtcCertificate = DtlsCertificateGenerator.generateSync(algorithm, namedCurve)

    suspend fun generateCertificate(
        algorithm: String = "ECDSA",
        namedCurve: String = "P-256"
    ): RtcCertificate {
        ensureWebRtcKNodeModulesRegistered()
        return webRtcGenerateBrowserCertificate(algorithm, namedCurve)
            ?: DtlsCertificateGenerator.generate(algorithm, namedCurve)
    }

    companion object {
        val shared: WebRtcPeerManager by lazy { WebRtcPeerManager() }
    }
}
