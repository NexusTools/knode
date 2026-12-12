package com.nexustools.knode.webrtc

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * W3C `RTCSctpTransport` exposing the underlying [RtcIceTransport], SCTP association state,
 * negotiated `maxMessageSize`, and `maxChannels`.
 */
class RtcSctpTransport(
    val transport: RtcIceTransport
) {
    private val lock = KNodePlatformLock()
    private var currentState: String = "connecting"
    private var currentMaxMessageSize: Double = 262_144.0
    private var currentMaxChannels: Int? = 65_535

    var onStateChange: ((String) -> Unit)? = null

    val state: String
        get() = lock.withLock { currentState }

    val maxMessageSize: Double
        get() = lock.withLock { currentMaxMessageSize }

    val maxChannels: Int?
        get() = lock.withLock { currentMaxChannels }

    internal fun updateState(next: String) {
        val changed = lock.withLock {
            if (currentState == next) false
            else {
                currentState = next
                true
            }
        }
        if (changed) onStateChange?.invoke(next)
    }

    internal fun updateLimits(maxMsgSize: Double, maxChan: Int?) {
        lock.withLock {
            currentMaxMessageSize = maxMsgSize
            currentMaxChannels = maxChan
        }
    }
}
