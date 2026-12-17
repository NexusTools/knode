package com.nexustools.knode.webrtc

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.webrtc.internal.webBridgeHasRtcPeerConnection
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

@JestSuite
val webRtcWebPlatformSuite: JestSuiteNode = jestSuite("WebRtcWebPlatformTest") {

    it("fails fast with KNodeUnsupportedCapabilityException when RTCPeerConnection is unavailable and delegates when present", timeoutMs = 20_000L) {
        if (!webBridgeHasRtcPeerConnection()) {
            var thrown: Throwable? = null
            try {
                WebRtcExtension.createPeerConnection()
            } catch (t: Throwable) {
                thrown = t
            }
            expect(thrown is KNodeUnsupportedCapabilityException).toBe(true)
            return@it
        }

        val scope = CoroutineScope(coroutineContext)
        val pcA = WebRtcExtension.createPeerConnection()
        val pcB = WebRtcExtension.createPeerConnection()
        val dcOpen = CompletableDeferred<Unit>()
        val gotMessage = CompletableDeferred<String>()
        try {
            val dcA = pcA.createDataChannel("web-test")
            dcA.onOpen = { if (!dcOpen.isCompleted) dcOpen.complete(Unit) }
            pcB.onDataChannel = { ch ->
                ch.onTextMessage = { msg ->
                    if (!gotMessage.isCompleted) gotMessage.complete(msg)
                }
            }
            pcA.onIceCandidate = { cand ->
                if (cand != null) {
                    scope.launch { pcB.addIceCandidateAsync(cand) }
                }
            }
            pcB.onIceCandidate = { cand ->
                if (cand != null) {
                    scope.launch { pcA.addIceCandidateAsync(cand) }
                }
            }

            val offer = pcA.createOfferAsync()
            pcA.setLocalDescriptionAsync(offer)
            pcB.setRemoteDescriptionAsync(offer)
            val answer = pcB.createAnswerAsync()
            pcB.setLocalDescriptionAsync(answer)
            pcA.setRemoteDescriptionAsync(answer)

            withTimeout(10_000L) { dcOpen.await() }
            dcA.send("web-rtc-ping")
            expect(withTimeout(10_000L) { gotMessage.await() }).toEqual("web-rtc-ping")

            val cert = WebRtcExtension.generateCertificate("ECDSA", "P-256")
            expect(cert.fingerprintAlgorithm.isNotEmpty()).toBe(true)
            expect(cert.fingerprint.isNotEmpty()).toBe(true)

            val stats = pcA.getStatsAsync()
            expect(stats.size > 0).toBe(true)
        } finally {
            pcA.close()
            pcB.close()
        }
    }
}
