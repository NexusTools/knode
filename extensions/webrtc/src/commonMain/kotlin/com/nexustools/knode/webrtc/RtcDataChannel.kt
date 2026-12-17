package com.nexustools.knode.webrtc

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * W3C `RTCDataChannel` supporting ordered/unordered, reliable/partially-reliable (`maxRetransmits` /
 * `maxPacketLifeTime`) UTF-8 text and binary messaging over SCTP + DTLS + UDP.
 */
class RtcDataChannel internal constructor(
    val label: String,
    val ordered: Boolean,
    val maxPacketLifeTime: Int?,
    val maxRetransmits: Int?,
    val protocol: String,
    val negotiated: Boolean,
    id: Int?,
    initialState: RtcDataChannelState,
    private val sendTextImpl: (RtcDataChannel, String) -> Unit,
    private val sendBinaryImpl: (RtcDataChannel, ByteArray) -> Unit,
    private val closeImpl: (RtcDataChannel) -> Unit
) {
    private val lock = KNodePlatformLock()
    private var assignedId: Int? = id
    private var currentState: RtcDataChannelState = initialState
    private var currentBufferedAmount: Long = 0L
    private var currentBufferedAmountLowThreshold: Long = 0L
    private var currentBinaryType: String = "blob"
    private var openDispatched: Boolean = false

    var onOpen: (() -> Unit)? = null
    var onClosing: (() -> Unit)? = null
    var onClose: (() -> Unit)? = null
    var onError: ((String) -> Unit)? = null
    var onTextMessage: ((String) -> Unit)? = null
    var onBinaryMessage: ((ByteArray) -> Unit)? = null
    var onBufferedAmountLow: (() -> Unit)? = null

    val id: Int?
        get() = lock.withLock { assignedId }

    val readyState: RtcDataChannelState
        get() = lock.withLock { currentState }

    val bufferedAmount: Long
        get() = lock.withLock { currentBufferedAmount }

    var bufferedAmountLowThreshold: Long
        get() = lock.withLock { currentBufferedAmountLowThreshold }
        set(value) {
            require(value >= 0L) { "bufferedAmountLowThreshold must be >= 0" }
            lock.withLock { currentBufferedAmountLowThreshold = value }
        }

    var binaryType: String
        get() = lock.withLock { currentBinaryType }
        set(value) {
            val norm = value.trim().lowercase()
            require(norm == "blob" || norm == "arraybuffer") {
                "Unsupported RTCDataChannel.binaryType '$value'"
            }
            lock.withLock { currentBinaryType = norm }
        }

    fun send(data: String) {
        val st = lock.withLock { currentState }
        if (st != RtcDataChannelState.OPEN) {
            throw WebRtcException(
                message = "RTCDataChannel.readyState is '${st.wireValue}', expected 'open'",
                code = "ERR_WEBRTC_INVALID_STATE"
            )
        }
        sendTextImpl(this, data)
    }

    fun send(data: ByteArray) {
        val st = lock.withLock { currentState }
        if (st != RtcDataChannelState.OPEN) {
            throw WebRtcException(
                message = "RTCDataChannel.readyState is '${st.wireValue}', expected 'open'",
                code = "ERR_WEBRTC_INVALID_STATE"
            )
        }
        sendBinaryImpl(this, data)
    }

    fun close() {
        val shouldNotifyClosing = lock.withLock {
            if (currentState == RtcDataChannelState.CLOSING || currentState == RtcDataChannelState.CLOSED) {
                false
            } else {
                currentState = RtcDataChannelState.CLOSING
                true
            }
        }
        if (shouldNotifyClosing) {
            onClosing?.invoke()
            closeImpl(this)
        }
    }

    internal fun assignIdIfAbsent(newId: Int): Int = lock.withLock {
        val cur = assignedId
        if (cur == null) {
            assignedId = newId
            newId
        } else {
            cur
        }
    }

    internal fun notifyOpen() {
        val fire = lock.withLock {
            if (currentState == RtcDataChannelState.CLOSED || currentState == RtcDataChannelState.CLOSING) {
                false
            } else {
                currentState = RtcDataChannelState.OPEN
                if (!openDispatched) {
                    openDispatched = true
                    true
                } else {
                    false
                }
            }
        }
        if (fire) {
            onOpen?.invoke()
        }
    }

    internal fun notifyRemoteClosingAndClosed() {
        val actions = lock.withLock {
            when (currentState) {
                RtcDataChannelState.CLOSED -> 0
                RtcDataChannelState.CLOSING -> {
                    currentState = RtcDataChannelState.CLOSED
                    2
                }
                else -> {
                    currentState = RtcDataChannelState.CLOSED
                    3
                }
            }
        }
        if ((actions and 1) != 0) onClosing?.invoke()
        if ((actions and 2) != 0) onClose?.invoke()
    }

    internal fun markClosed() {
        val fireClose = lock.withLock {
            if (currentState == RtcDataChannelState.CLOSED) false
            else {
                currentState = RtcDataChannelState.CLOSED
                true
            }
        }
        if (fireClose) {
            onClose?.invoke()
        }
    }

    internal fun addBufferedBytes(delta: Long) {
        if (delta <= 0L) return
        lock.withLock {
            currentBufferedAmount += delta
        }
    }

    internal fun consumeBufferedBytes(delta: Long) {
        if (delta <= 0L) return
        val fireLow = lock.withLock {
            val prev = currentBufferedAmount
            val next = (prev - delta).coerceAtLeast(0L)
            currentBufferedAmount = next
            prev > currentBufferedAmountLowThreshold && next <= currentBufferedAmountLowThreshold
        }
        if (fireLow) {
            onBufferedAmountLow?.invoke()
        }
    }

    internal fun deliverTextMessage(text: String) {
        if (lock.withLock { currentState == RtcDataChannelState.OPEN }) {
            onTextMessage?.invoke(text)
        }
    }

    internal fun deliverBinaryMessage(bytes: ByteArray) {
        if (lock.withLock { currentState == RtcDataChannelState.OPEN }) {
            onBinaryMessage?.invoke(bytes)
        }
    }

    internal fun deliverError(message: String) {
        onError?.invoke(message)
    }
}
