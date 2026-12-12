package com.nexustools.knode.webrtc

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * W3C `RTCIceTransport` exposing gathered local candidates, remote candidates, selected candidate
 * pair, and ICE transport state.
 */
class RtcIceTransport(
    val component: String = "rtp"
) {
    private val lock = KNodePlatformLock()
    private var currentRole: String = "unknown"
    private var currentState: RtcIceConnectionState = RtcIceConnectionState.NEW
    private var currentGatheringState: RtcIceGatheringState = RtcIceGatheringState.NEW
    private val localCandidates = ArrayList<RtcIceCandidate>()
    private val remoteCandidates = ArrayList<RtcIceCandidate>()
    private var selectedPair: RtcIceCandidatePair? = null
    private var localUfrag: String = ""
    private var localPwd: String = ""
    private var remoteUfrag: String = ""
    private var remotePwd: String = ""

    var onStateChange: ((RtcIceConnectionState) -> Unit)? = null
    var onGatheringStateChange: ((RtcIceGatheringState) -> Unit)? = null
    var onSelectedCandidatePairChange: ((RtcIceCandidatePair?) -> Unit)? = null

    val role: String
        get() = lock.withLock { currentRole }

    val state: RtcIceConnectionState
        get() = lock.withLock { currentState }

    val gatheringState: RtcIceGatheringState
        get() = lock.withLock { currentGatheringState }

    fun getLocalCandidates(): List<RtcIceCandidate> = lock.withLock { localCandidates.toList() }

    fun getRemoteCandidates(): List<RtcIceCandidate> = lock.withLock { remoteCandidates.toList() }

    fun getSelectedCandidatePair(): RtcIceCandidatePair? = lock.withLock { selectedPair }

    fun getLocalParameters(): Pair<String, String>? = lock.withLock {
        if (localUfrag.isEmpty()) null else localUfrag to localPwd
    }

    fun getRemoteParameters(): Pair<String, String>? = lock.withLock {
        if (remoteUfrag.isEmpty()) null else remoteUfrag to remotePwd
    }

    internal fun setRole(newRole: String) {
        lock.withLock { currentRole = newRole }
    }

    internal fun setLocalParameters(ufrag: String, pwd: String) {
        lock.withLock {
            localUfrag = ufrag
            localPwd = pwd
        }
    }

    internal fun setRemoteParameters(ufrag: String, pwd: String) {
        lock.withLock {
            remoteUfrag = ufrag
            remotePwd = pwd
        }
    }

    internal fun addLocalCandidate(candidate: RtcIceCandidate) {
        lock.withLock {
            if (localCandidates.none { it.candidate == candidate.candidate }) {
                localCandidates.add(candidate)
            }
        }
    }

    internal fun clearLocalCandidates() {
        lock.withLock { localCandidates.clear() }
    }

    internal fun addRemoteCandidate(candidate: RtcIceCandidate) {
        lock.withLock {
            if (remoteCandidates.none { it.candidate == candidate.candidate }) {
                remoteCandidates.add(candidate)
            }
        }
    }

    internal fun updateState(next: RtcIceConnectionState) {
        val changed = lock.withLock {
            if (currentState == next) false
            else {
                currentState = next
                true
            }
        }
        if (changed) onStateChange?.invoke(next)
    }

    internal fun updateGatheringState(next: RtcIceGatheringState) {
        val changed = lock.withLock {
            if (currentGatheringState == next) false
            else {
                currentGatheringState = next
                true
            }
        }
        if (changed) onGatheringStateChange?.invoke(next)
    }

    internal fun updateSelectedPair(pair: RtcIceCandidatePair?) {
        val changed = lock.withLock {
            if (selectedPair == pair) false
            else {
                selectedPair = pair
                true
            }
        }
        if (changed) onSelectedCandidatePairChange?.invoke(pair)
    }
}
