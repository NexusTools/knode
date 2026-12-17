package com.nexustools.knode.webrtc

import com.nexustools.knode.api.KNodeDgramSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.dgram.KNodeDgram
import com.nexustools.knode.modules.dns.KNodeDns
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.webrtc.internal.DtlsCertificateGenerator
import com.nexustools.knode.webrtc.internal.DtlsTransportSession
import com.nexustools.knode.webrtc.internal.WebRtcBrowserPeerDriver
import com.nexustools.knode.webrtc.internal.WebRtcBrowserPeerListener
import com.nexustools.knode.webrtc.internal.ensureWebRtcKNodeModulesRegistered
import com.nexustools.knode.webrtc.internal.webRtcCreateBrowserPeerDriver
import com.nexustools.knode.webrtc.internal.webRtcCurrentEpochMs
import com.nexustools.knode.webrtc.internal.webRtcRandomUuid
import kotlin.time.TimeSource

/**
 * Genuine W3C `RTCPeerConnection` backed by `knode:dgram` UDP sockets, RFC 5389 STUN/ICE
 * connectivity checks, X.509 DTLS 1.2 AES-128-GCM transport encryption (`knode:crypto`), and
 * RFC 4960/8831/8832 SCTP + DCEP data channels.
 */
class RtcPeerConnection(
    configuration: RtcConfiguration = RtcConfiguration(),
    val id: String = generatePeerId()
) {
    private data class UnackedSctpChunk(
        val tsn: Long,
        val chunk: SctpChunk,
        val channel: RtcDataChannel?,
        val payloadBytes: Long,
        var lastSentMark: TimeSource.Monotonic.ValueTimeMark,
        val createdMark: TimeSource.Monotonic.ValueTimeMark,
        var retransmits: Int = 0
    )

    private data class QueuedInboundData(
        val streamSeq: Int,
        val ppid: Long,
        val userData: ByteArray
    )

    private data class InboundDatagram(
        val bytes: ByteArray,
        val srcAddr: String,
        val srcPort: Int
    )

    private data class OutboundSendTask(
        val bytes: ByteArray,
        val address: String,
        val port: Int,
        val socket: KNodeDgramSocket
    )

    private enum class GatherTxKind { STUN_BINDING, TURN_ALLOCATE }

    private data class IceServerEndpoint(
        val scheme: String,
        val host: String,
        val port: Int,
        val username: String?,
        val credential: String?
    )

    private data class PendingGatherTx(
        val kind: GatherTxKind,
        var txId: ByteArray,
        val endpoint: IceServerEndpoint,
        val firstMid: String,
        val localHost: String,
        val localPort: Int,
        val foundation: String,
        var serverIp: String? = null,
        var authenticatedRetry: Boolean = false,
        var realm: String? = null,
        var nonce: String? = null,
        var longTermKey: ByteArray? = null,
        var done: Boolean = false
    )

    private data class TurnAllocation(
        val serverIp: String,
        val serverPort: Int,
        val relayedAddress: StunXorAddress,
        val username: String?,
        val realm: String?,
        val nonce: String?,
        val longTermKey: ByteArray?,
        val permittedIps: MutableSet<String> = HashSet(),
        val pendingPermTxIds: MutableMap<String, String> = HashMap()
    )

    private class DataChannelState(
        val channel: RtcDataChannel,
        var dcepOpenSent: Boolean = false,
        var nextOutboundStreamSeq: Int = 0,
        var nextInboundStreamSeq: Int = 0,
        val reorderBuffer: MutableList<QueuedInboundData> = ArrayList()
    )

    private companion object {
        const val CHUNK_RE_CONFIG: Int = 0x82
        const val DEFAULT_SCTP_PORT: Int = 5000
        const val DEFAULT_MAX_MESSAGE_SIZE: Long = 262_144L
        const val SCTP_ARWND: Long = 262_144L
        const val RETRANSMIT_TICK_MS: Long = 25L
        const val GATHER_TIMEOUT_MS: Long = 1_500L

        private fun generatePeerId(): String {
            ensureWebRtcKNodeModulesRegistered()
            return webRtcRandomUuid()
        }

        private fun randomAlnum(length: Int): String {
            val chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
            val bytes = KNodeCrypto.randomBytes(length).toByteArray()
            return buildString(length) {
                for (b in bytes) {
                    append(chars[(b.toInt() and 0xFF) % chars.length])
                }
            }
        }

        private fun randomUInt32(): Long {
            val b = KNodeCrypto.randomBytes(4).toByteArray()
            return ((b[0].toLong() and 0xFFL) shl 24) or
                ((b[1].toLong() and 0xFFL) shl 16) or
                ((b[2].toLong() and 0xFFL) shl 8) or
                (b[3].toLong() and 0xFFL)
        }

        private fun randomULong(): ULong {
            val b = KNodeCrypto.randomBytes(8).toByteArray()
            var acc = 0UL
            for (i in 0 until 8) {
                acc = (acc shl 8) or (b[i].toULong() and 0xFFUL)
            }
            return acc
        }

        private fun isIpv4Literal(host: String): Boolean {
            val parts = host.split('.')
            if (parts.size != 4) return false
            return parts.all { seg ->
                val n = seg.toIntOrNull()
                n != null && n in 0..255
            }
        }

        private fun txKey(txId: ByteArray): String = buildString(txId.size * 2) {
            for (b in txId) {
                val v = b.toInt() and 0xFF
                append("0123456789abcdef"[v ushr 4])
                append("0123456789abcdef"[v and 0x0F])
            }
        }
    }

    private val lock = KNodePlatformLock()
    private val eventLoop: KNodeEventLoop = KNodeEventLoop.current()
    private var currentConfig: RtcConfiguration = configuration

    private val browserDriver: WebRtcBrowserPeerDriver? = webRtcCreateBrowserPeerDriver(
        configuration = configuration,
        listener = object : WebRtcBrowserPeerListener {
            override fun onSignalingStateChange(state: RtcSignalingState) {
                this@RtcPeerConnection.onSignalingStateChange?.invoke(state)
            }

            override fun onIceGatheringStateChange(state: RtcIceGatheringState) {
                iceTransport.updateGatheringState(state)
                this@RtcPeerConnection.onIceGatheringStateChange?.invoke(state)
            }

            override fun onIceConnectionStateChange(state: RtcIceConnectionState) {
                iceTransport.updateState(state)
                this@RtcPeerConnection.onIceConnectionStateChange?.invoke(state)
            }

            override fun onConnectionStateChange(state: RtcPeerConnectionState) {
                this@RtcPeerConnection.onConnectionStateChange?.invoke(state)
            }

            override fun onIceCandidate(candidate: RtcIceCandidate?) {
                if (candidate != null) {
                    iceTransport.addLocalCandidate(candidate)
                }
                this@RtcPeerConnection.onIceCandidate?.invoke(candidate)
            }

            override fun onDataChannel(channel: RtcDataChannel) {
                this@RtcPeerConnection.onDataChannel?.invoke(channel)
            }

            override fun onNegotiationNeeded() {
                this@RtcPeerConnection.onNegotiationNeeded?.invoke()
            }

            override fun onIceCandidateError(message: String) {
                this@RtcPeerConnection.onIceCandidateError?.invoke(701, message, "", 0)
            }
        }
    )

    private val localUfrag: String = if (browserDriver == null) randomAlnum(8) else ""
    private val localPwd: String = if (browserDriver == null) randomAlnum(24) else ""
    private val iceTieBreaker: ULong = if (browserDriver == null) randomULong() else 0UL
    private val localSdpSessionId: String = if (browserDriver == null) {
        ((randomUInt32() and 0x7FFF_FFFFL) + 10000L).toString()
    } else {
        "0"
    }
    private var localSdpSessionVersion: Long = 2L

    private var cachedCertificate: RtcCertificate? = configuration.certificates.firstOrNull()

    val iceTransport: RtcIceTransport = RtcIceTransport().apply {
        if (browserDriver == null) {
            setLocalParameters(localUfrag, localPwd)
        }
    }
    val sctp: RtcSctpTransport = RtcSctpTransport(iceTransport)

    private var curSignalingState: RtcSignalingState = RtcSignalingState.STABLE
    private var curIceGatheringState: RtcIceGatheringState = RtcIceGatheringState.NEW
    private var curIceConnectionState: RtcIceConnectionState = RtcIceConnectionState.NEW
    private var curConnectionState: RtcPeerConnectionState = RtcPeerConnectionState.NEW

    private var curLocalDesc: RtcSessionDescription? = null
    private var pendLocalDesc: RtcSessionDescription? = null
    private var curRemoteDesc: RtcSessionDescription? = null
    private var pendRemoteDesc: RtcSessionDescription? = null

    private var remoteUfrag: String = ""
    private var remotePwd: String = ""
    private var remoteFingerprintAlg: String? = null
    private var remoteFingerprintVal: String? = null
    private var remoteSetup: String = "actpass"
    private var localSetup: String = "actpass"
    private var remoteSctpPort: Int = DEFAULT_SCTP_PORT
    private var negotiatedMaxMessageSize: Long = DEFAULT_MAX_MESSAGE_SIZE
    private var isControlling: Boolean = true
    private var remoteCandidatesComplete: Boolean = false

    private var socket: KNodeDgramSocket? = null
    private var socketMsgDisposable: KNodeDisposable? = null
    private var socketErrDisposable: KNodeDisposable? = null
    private val pendingInboundDatagrams = ArrayDeque<InboundDatagram>()
    private var inboundDrainActive: Boolean = false
    private val pendingOutboundDatagrams = ArrayDeque<OutboundSendTask>()
    private var outboundSendActive: Boolean = false
    private var boundHost: String = configuration.localBindAddress
    private var boundPort: Int = 0
    private var bindInProgress: Boolean = false
    private var localCandidatesGathered: Boolean = false
    private val pendingGatherTxs = LinkedHashMap<String, PendingGatherTx>()
    private var gatherTimeoutTimer: KNodeTimerHandle? = null
    private var turnAllocation: TurnAllocation? = null

    private var remoteHost: String? = null
    private var remotePort: Int = 0
    private var selectedRemoteIsRelay: Boolean = false
    private var pendingStunTxId: ByteArray? = null
    private var localCheckSucceeded: Boolean = false
    private var remoteCheckReceived: Boolean = false
    private var iceCheckAttemptCount: Int = 0

    private var dtlsSession: DtlsTransportSession? = null
    private var dtlsClientRole: Boolean = false

    // SCTP state
    private enum class SctpState { IDLE, INIT_SENT, COOKIE_ECHO_SENT, CONNECTED, CLOSED }
    private var sctpState: SctpState = SctpState.IDLE
    private var localSctpTag: Long = if (browserDriver == null) (randomUInt32() and 0x7FFF_FFFFL).coerceAtLeast(1L) else 1L
    private var remoteSctpTag: Long = 0L
    private var nextOutboundTsn: Long = if (browserDriver == null) (randomUInt32() and 0x0FFF_FFFFL) + 1L else 1L
    private var remoteCumulativeTsn: Long = 0L
    private val unackedChunks = ArrayList<UnackedSctpChunk>()
    private var cachedInitChunk: SctpChunk? = null
    private var cachedCookieEchoChunk: SctpChunk? = null

    // Data channels & transceivers
    private val dataChannelsByKey = LinkedHashMap<Int, DataChannelState>()
    private val unindexedDataChannels = ArrayList<DataChannelState>()
    private var nextEvenStreamId: Int = 0
    private var nextOddStreamId: Int = 1
    private val transceivers = ArrayList<RtcRtpTransceiver>()
    private var nextMidIndex: Int = 1

    private var retransmitTimer: KNodeTimerHandle? = null

    // Stats counters
    private var bytesSent: Long = 0L
    private var bytesReceived: Long = 0L
    private var packetsSent: Long = 0L
    private var packetsReceived: Long = 0L
    private var messagesSent: Long = 0L
    private var messagesReceived: Long = 0L

    internal var onInternalClosed: (() -> Unit)? = null
    var onNegotiationNeeded: (() -> Unit)? = null
    var onIceCandidate: ((RtcIceCandidate?) -> Unit)? = null
    var onIceCandidateError: ((Int, String, String, Int) -> Unit)? = null
    var onSignalingStateChange: ((RtcSignalingState) -> Unit)? = null
    var onIceConnectionStateChange: ((RtcIceConnectionState) -> Unit)? = null
    var onIceGatheringStateChange: ((RtcIceGatheringState) -> Unit)? = null
    var onConnectionStateChange: ((RtcPeerConnectionState) -> Unit)? = null
    var onDataChannel: ((RtcDataChannel) -> Unit)? = null
    var onTrack: ((RtcRtpTransceiver) -> Unit)? = null

    val localDescription: RtcSessionDescription?
        get() = browserDriver?.localDescription ?: lock.withLock { pendLocalDesc ?: curLocalDesc }

    val currentLocalDescription: RtcSessionDescription?
        get() = browserDriver?.currentLocalDescription ?: lock.withLock { curLocalDesc }

    val pendingLocalDescription: RtcSessionDescription?
        get() = browserDriver?.pendingLocalDescription ?: lock.withLock { pendLocalDesc }

    val remoteDescription: RtcSessionDescription?
        get() = browserDriver?.remoteDescription ?: lock.withLock { pendRemoteDesc ?: curRemoteDesc }

    val currentRemoteDescription: RtcSessionDescription?
        get() = browserDriver?.currentRemoteDescription ?: lock.withLock { curRemoteDesc }

    val pendingRemoteDescription: RtcSessionDescription?
        get() = browserDriver?.pendingRemoteDescription ?: lock.withLock { pendRemoteDesc }

    val signalingState: RtcSignalingState
        get() = browserDriver?.signalingState ?: lock.withLock { curSignalingState }

    val iceGatheringState: RtcIceGatheringState
        get() = browserDriver?.iceGatheringState ?: lock.withLock { curIceGatheringState }

    val iceConnectionState: RtcIceConnectionState
        get() = browserDriver?.iceConnectionState ?: lock.withLock { curIceConnectionState }

    val connectionState: RtcPeerConnectionState
        get() = browserDriver?.connectionState ?: lock.withLock { curConnectionState }

    val canTrickleIceCandidates: Boolean?
        get() = remoteDescription?.let { true }

    fun getConfiguration(): RtcConfiguration = lock.withLock { currentConfig }

    fun setConfiguration(config: RtcConfiguration) {
        val driver = browserDriver
        if (driver != null) {
            lock.withLock {
                if (curSignalingState == RtcSignalingState.CLOSED) {
                    throw WebRtcException("RTCPeerConnection is closed", code = "ERR_WEBRTC_INVALID_STATE")
                }
                currentConfig = config
            }
            driver.setConfiguration(config)
            return
        }
        lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                throw WebRtcException("RTCPeerConnection is closed", code = "ERR_WEBRTC_INVALID_STATE")
            }
            currentConfig = config
        }
    }

    fun getSenders(): List<RtcRtpSender> = lock.withLock { transceivers.map { it.sender } }

    fun getReceivers(): List<RtcRtpReceiver> = lock.withLock { transceivers.map { it.receiver } }

    fun getTransceivers(): List<RtcRtpTransceiver> = lock.withLock { transceivers.toList() }

    fun addTrack(track: RtcMediaTrack, streamIds: List<String> = emptyList()): RtcRtpSender {
        if (browserDriver != null) {
            throw KNodeUnsupportedCapabilityException(
                capability = "RTCPeerConnection.addTrack",
                message = "Browser addTrack requires MediaStreamTrack interop; use createDataChannel or addTrack on system targets"
            )
        }
        val sender = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                throw WebRtcException("RTCPeerConnection is closed", code = "ERR_WEBRTC_INVALID_STATE")
            }
            val reusable = transceivers.firstOrNull {
                !it.stopped && it.kind == track.kind && it.sender.track == null
            }
            if (reusable != null) {
                reusable.sender.track = track
                reusable.sender
            } else {
                val mid = (nextMidIndex++).toString()
                val snd = RtcRtpSender(webRtcRandomUuid(), track, streamIds, iceTransport)
                val rcv = RtcRtpReceiver(
                    webRtcRandomUuid(),
                    RtcMediaTrack(webRtcRandomUuid(), track.kind, "remote-${track.kind}"),
                    iceTransport
                )
                transceivers.add(
                    RtcRtpTransceiver(
                        mid = mid,
                        kind = track.kind,
                        sender = snd,
                        receiver = rcv,
                        direction = RtcRtpTransceiverDirection.SENDRECV
                    )
                )
                snd
            }
        }
        onNegotiationNeeded?.invoke()
        return sender
    }

    fun removeTrack(sender: RtcRtpSender) {
        val changed = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                throw WebRtcException("RTCPeerConnection is closed", code = "ERR_WEBRTC_INVALID_STATE")
            }
            val tr = transceivers.firstOrNull { it.sender === sender } ?: return@withLock false
            if (tr.sender.track != null) {
                tr.sender.track = null
                if (tr.direction == RtcRtpTransceiverDirection.SENDRECV) {
                    tr.direction = RtcRtpTransceiverDirection.RECVONLY
                } else if (tr.direction == RtcRtpTransceiverDirection.SENDONLY) {
                    tr.direction = RtcRtpTransceiverDirection.INACTIVE
                }
                true
            } else {
                false
            }
        }
        if (changed) onNegotiationNeeded?.invoke()
    }

    fun addTransceiver(
        kind: String,
        track: RtcMediaTrack? = null,
        direction: RtcRtpTransceiverDirection = RtcRtpTransceiverDirection.SENDRECV,
        streamIds: List<String> = emptyList()
    ): RtcRtpTransceiver {
        if (browserDriver != null) {
            throw KNodeUnsupportedCapabilityException(
                capability = "RTCPeerConnection.addTransceiver",
                message = "Browser addTransceiver requires MediaStreamTrack interop; use createDataChannel on web targets"
            )
        }
        val normKind = kind.trim().lowercase()
        require(normKind == "audio" || normKind == "video") {
            "Unsupported media kind '$kind'"
        }
        val tr = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                throw WebRtcException("RTCPeerConnection is closed", code = "ERR_WEBRTC_INVALID_STATE")
            }
            val mid = (nextMidIndex++).toString()
            val snd = RtcRtpSender(webRtcRandomUuid(), track, streamIds, iceTransport)
            val rcv = RtcRtpReceiver(
                webRtcRandomUuid(),
                RtcMediaTrack(webRtcRandomUuid(), normKind, "remote-$normKind"),
                iceTransport
            )
            RtcRtpTransceiver(
                mid = mid,
                kind = normKind,
                sender = snd,
                receiver = rcv,
                direction = direction
            ).also { transceivers.add(it) }
        }
        onNegotiationNeeded?.invoke()
        return tr
    }

    fun createDataChannel(
        label: String,
        options: RtcDataChannelInit = RtcDataChannelInit()
    ): RtcDataChannel {
        val driver = browserDriver
        if (driver != null) {
            if (lock.withLock { curSignalingState == RtcSignalingState.CLOSED }) {
                throw WebRtcException("RTCPeerConnection is closed", code = "ERR_WEBRTC_INVALID_STATE")
            }
            return driver.createDataChannel(label, options)
        }
        val (dcState, needsNegotiation, isSctpReady) = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                throw WebRtcException("RTCPeerConnection is closed", code = "ERR_WEBRTC_INVALID_STATE")
            }
            val explicitId = options.id
            if (explicitId != null) {
                require(explicitId in 0..65534) { "Invalid RTCDataChannel id $explicitId" }
                if (explicitId in dataChannelsByKey) {
                    throw WebRtcException("DataChannel id $explicitId is already in use", code = "ERR_WEBRTC_INVALID_STATE")
                }
            }
            val channel = RtcDataChannel(
                label = label,
                ordered = options.ordered,
                maxPacketLifeTime = options.maxPacketLifeTime,
                maxRetransmits = options.maxRetransmits,
                protocol = options.protocol,
                negotiated = options.negotiated,
                id = explicitId,
                initialState = RtcDataChannelState.CONNECTING,
                sendTextImpl = { ch, text -> sendDataChannelPayload(ch, text.encodeToByteArray(), isBinary = false) },
                sendBinaryImpl = { ch, bytes -> sendDataChannelPayload(ch, bytes, isBinary = true) },
                closeImpl = { ch -> closeDataChannel(ch) }
            )
            val state = DataChannelState(channel)
            val firstChannel = dataChannelsByKey.isEmpty() && unindexedDataChannels.isEmpty()
            if (explicitId != null) {
                dataChannelsByKey[explicitId] = state
            } else {
                unindexedDataChannels.add(state)
            }
            Triple(state, firstChannel, sctpState == SctpState.CONNECTED)
        }
        if (isSctpReady) {
            openDataChannelOverSctp(dcState)
        }
        if (needsNegotiation) {
            onNegotiationNeeded?.invoke()
        }
        return dcState.channel
    }

    fun createOffer(iceRestart: Boolean = false): RtcSessionDescription {
        if (browserDriver != null) {
            throw KNodeUnsupportedCapabilityException(
                capability = "RTCPeerConnection.createOffer.sync",
                message = "Browser RTCPeerConnection operations are async; call createOfferAsync()"
            )
        }
        val cert = ensureCertificate()
        val sdp = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                throw WebRtcException("RTCPeerConnection is closed", code = "ERR_WEBRTC_INVALID_STATE")
            }
            isControlling = true
            iceTransport.setRole("controlling")
            if (iceRestart) {
                localSdpSessionVersion++
            }
            val setupRole = "actpass"
            localSetup = setupRole
            buildSdpDocumentLocked(cert = cert, setupRole = setupRole, remoteSections = null).toSdpString()
        }
        return RtcSessionDescription(RtcSdpType.OFFER, sdp)
    }

    suspend fun createOfferAsync(iceRestart: Boolean = false): RtcSessionDescription {
        val driver = browserDriver
        if (driver != null) {
            return driver.createOffer(iceRestart)
        }
        return createOffer(iceRestart)
    }

    fun createAnswer(): RtcSessionDescription {
        if (browserDriver != null) {
            throw KNodeUnsupportedCapabilityException(
                capability = "RTCPeerConnection.createAnswer.sync",
                message = "Browser RTCPeerConnection operations are async; call createAnswerAsync()"
            )
        }
        val cert = ensureCertificate()
        val sdp = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                throw WebRtcException("RTCPeerConnection is closed", code = "ERR_WEBRTC_INVALID_STATE")
            }
            if (curSignalingState != RtcSignalingState.HAVE_REMOTE_OFFER &&
                curSignalingState != RtcSignalingState.HAVE_LOCAL_PRANSWER
            ) {
                throw WebRtcException(
                    message = "Cannot createAnswer in signalingState '${curSignalingState.wireValue}'",
                    code = "ERR_WEBRTC_INVALID_STATE"
                )
            }
            isControlling = false
            iceTransport.setRole("controlled")
            val setupRole = when (remoteSetup) {
                "active" -> "passive"
                "passive" -> "active"
                else -> "active"
            }
            localSetup = setupRole
            val remoteDoc = (pendRemoteDesc ?: curRemoteDesc)?.let { SdpParser.parse(it.sdp) }
            buildSdpDocumentLocked(cert = cert, setupRole = setupRole, remoteSections = remoteDoc?.mediaSections).toSdpString()
        }
        return RtcSessionDescription(RtcSdpType.ANSWER, sdp)
    }

    suspend fun createAnswerAsync(): RtcSessionDescription {
        val driver = browserDriver
        if (driver != null) {
            return driver.createAnswer()
        }
        return createAnswer()
    }

    fun setLocalDescription(description: RtcSessionDescription? = null) {
        if (browserDriver != null) {
            throw KNodeUnsupportedCapabilityException(
                capability = "RTCPeerConnection.setLocalDescription.sync",
                message = "Browser RTCPeerConnection operations are async; call setLocalDescriptionAsync()"
            )
        }
        val target = description ?: when (lock.withLock { curSignalingState }) {
            RtcSignalingState.HAVE_REMOTE_OFFER,
            RtcSignalingState.HAVE_LOCAL_PRANSWER -> createAnswer()
            else -> createOffer()
        }

        val (prevSigState, nextSigState, parsedSetup) = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                throw WebRtcException("RTCPeerConnection is closed", code = "ERR_WEBRTC_INVALID_STATE")
            }
            val parsed = SdpParser.parse(target.sdp)
            val mSetup = parsed.mediaSections.firstOrNull()?.setup
            val oldState = curSignalingState
            val newState = when (target.type) {
                RtcSdpType.OFFER -> {
                    if (oldState != RtcSignalingState.STABLE && oldState != RtcSignalingState.HAVE_LOCAL_OFFER) {
                        throw WebRtcException(
                            message = "Cannot apply local offer in state '${oldState.wireValue}'",
                            code = "ERR_WEBRTC_INVALID_STATE"
                        )
                    }
                    pendLocalDesc = target
                    RtcSignalingState.HAVE_LOCAL_OFFER
                }
                RtcSdpType.PRANSWER -> {
                    if (oldState != RtcSignalingState.HAVE_REMOTE_OFFER && oldState != RtcSignalingState.HAVE_LOCAL_PRANSWER) {
                        throw WebRtcException(
                            message = "Cannot apply local pranswer in state '${oldState.wireValue}'",
                            code = "ERR_WEBRTC_INVALID_STATE"
                        )
                    }
                    pendLocalDesc = target
                    RtcSignalingState.HAVE_LOCAL_PRANSWER
                }
                RtcSdpType.ANSWER -> {
                    if (oldState != RtcSignalingState.HAVE_REMOTE_OFFER && oldState != RtcSignalingState.HAVE_LOCAL_PRANSWER) {
                        throw WebRtcException(
                            message = "Cannot apply local answer in state '${oldState.wireValue}'",
                            code = "ERR_WEBRTC_INVALID_STATE"
                        )
                    }
                    curLocalDesc = target
                    curRemoteDesc = pendRemoteDesc ?: curRemoteDesc
                    pendLocalDesc = null
                    pendRemoteDesc = null
                    RtcSignalingState.STABLE
                }
                RtcSdpType.ROLLBACK -> {
                    pendLocalDesc = null
                    RtcSignalingState.STABLE
                }
            }
            curSignalingState = newState
            if (mSetup != null) {
                localSetup = mSetup
            }
            Triple(oldState, newState, mSetup)
        }

        if (parsedSetup != null) {
            configureDtlsRoleIfReady()
        }
        if (prevSigState != nextSigState) {
            onSignalingStateChange?.invoke(nextSigState)
        }
        if (target.type != RtcSdpType.ROLLBACK) {
            ensureSocketBoundAndGather()
        }
        maybeStartIceChecks()
    }

    suspend fun setLocalDescriptionAsync(description: RtcSessionDescription? = null) {
        val driver = browserDriver
        if (driver != null) {
            driver.setLocalDescription(description)
            return
        }
        setLocalDescription(description)
    }

    fun setRemoteDescription(description: RtcSessionDescription) {
        if (browserDriver != null) {
            throw KNodeUnsupportedCapabilityException(
                capability = "RTCPeerConnection.setRemoteDescription.sync",
                message = "Browser RTCPeerConnection operations are async; call setRemoteDescriptionAsync()"
            )
        }
        val parsed = SdpParser.parse(description.sdp)
        val firstMedia = parsed.mediaSections.firstOrNull()
        val ufrag = firstMedia?.iceUfrag ?: parsed.sessionIceUfrag ?: ""
        val pwd = firstMedia?.icePwd ?: parsed.sessionIcePwd ?: ""
        val fpAlg = firstMedia?.fingerprintAlgorithm ?: parsed.sessionFingerprintAlgorithm
        val fpVal = firstMedia?.fingerprintValue ?: parsed.sessionFingerprintValue
        val setup = firstMedia?.setup ?: "actpass"
        val sctpPort = firstMedia?.sctpPort ?: DEFAULT_SCTP_PORT
        val maxMsgSize = firstMedia?.maxMessageSize ?: DEFAULT_MAX_MESSAGE_SIZE
        val sdpCandidates = parsed.mediaSections.flatMap { it.candidates }

        val (prevSigState, nextSigState, newRemoteTransceivers) = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                throw WebRtcException("RTCPeerConnection is closed", code = "ERR_WEBRTC_INVALID_STATE")
            }
            val oldState = curSignalingState
            val newState = when (description.type) {
                RtcSdpType.OFFER -> {
                    if (oldState != RtcSignalingState.STABLE && oldState != RtcSignalingState.HAVE_REMOTE_OFFER) {
                        throw WebRtcException(
                            message = "Cannot apply remote offer in state '${oldState.wireValue}'",
                            code = "ERR_WEBRTC_INVALID_STATE"
                        )
                    }
                    pendRemoteDesc = description
                    RtcSignalingState.HAVE_REMOTE_OFFER
                }
                RtcSdpType.PRANSWER -> {
                    if (oldState != RtcSignalingState.HAVE_LOCAL_OFFER && oldState != RtcSignalingState.HAVE_REMOTE_PRANSWER) {
                        throw WebRtcException(
                            message = "Cannot apply remote pranswer in state '${oldState.wireValue}'",
                            code = "ERR_WEBRTC_INVALID_STATE"
                        )
                    }
                    pendRemoteDesc = description
                    RtcSignalingState.HAVE_REMOTE_PRANSWER
                }
                RtcSdpType.ANSWER -> {
                    if (oldState != RtcSignalingState.HAVE_LOCAL_OFFER && oldState != RtcSignalingState.HAVE_REMOTE_PRANSWER) {
                        throw WebRtcException(
                            message = "Cannot apply remote answer in state '${oldState.wireValue}'",
                            code = "ERR_WEBRTC_INVALID_STATE"
                        )
                    }
                    curRemoteDesc = description
                    curLocalDesc = pendLocalDesc ?: curLocalDesc
                    pendRemoteDesc = null
                    pendLocalDesc = null
                    RtcSignalingState.STABLE
                }
                RtcSdpType.ROLLBACK -> {
                    pendRemoteDesc = null
                    RtcSignalingState.STABLE
                }
            }
            curSignalingState = newState
            if (ufrag.isNotEmpty()) remoteUfrag = ufrag
            if (pwd.isNotEmpty()) remotePwd = pwd
            if (fpAlg != null) remoteFingerprintAlg = fpAlg
            if (fpVal != null) remoteFingerprintVal = fpVal
            remoteSetup = setup
            remoteSctpPort = sctpPort
            negotiatedMaxMessageSize = maxMsgSize
            sctp.updateLimits(maxMsgSize.toDouble(), 65_535)

            val createdTracks = ArrayList<RtcRtpTransceiver>()
            for ((idx, sec) in parsed.mediaSections.withIndex()) {
                if (sec.kind == "audio" || sec.kind == "video") {
                    val mid = sec.mid ?: idx.toString()
                    val existing = transceivers.firstOrNull { it.mid == mid }
                    if (existing == null) {
                        val tr = RtcRtpTransceiver(
                            mid = mid,
                            kind = sec.kind,
                            sender = RtcRtpSender(webRtcRandomUuid(), null, emptyList(), iceTransport),
                            receiver = RtcRtpReceiver(
                                webRtcRandomUuid(),
                                RtcMediaTrack(webRtcRandomUuid(), sec.kind, "remote-${sec.kind}"),
                                iceTransport
                            ),
                            direction = RtcRtpTransceiverDirection.RECVONLY,
                            currentDirection = RtcRtpTransceiverDirection.RECVONLY
                        )
                        transceivers.add(tr)
                        createdTracks.add(tr)
                    } else {
                        existing.currentDirection = existing.direction
                    }
                }
            }
            Triple(oldState, newState, createdTracks)
        }

        if (ufrag.isNotEmpty() || pwd.isNotEmpty()) {
            iceTransport.setRemoteParameters(ufrag, pwd)
        }
        configureDtlsRoleIfReady()

        for (cand in sdpCandidates) {
            addIceCandidate(cand)
        }

        if (prevSigState != nextSigState) {
            onSignalingStateChange?.invoke(nextSigState)
        }
        for (tr in newRemoteTransceivers) {
            onTrack?.invoke(tr)
        }
        maybeStartIceChecks()
    }

    suspend fun setRemoteDescriptionAsync(description: RtcSessionDescription) {
        val driver = browserDriver
        if (driver != null) {
            driver.setRemoteDescription(description)
            return
        }
        setRemoteDescription(description)
    }

    fun addIceCandidate(candidate: RtcIceCandidate?) {
        if (browserDriver != null) {
            throw KNodeUnsupportedCapabilityException(
                capability = "RTCPeerConnection.addIceCandidate.sync",
                message = "Browser RTCPeerConnection operations are async; call addIceCandidateAsync()"
            )
        }
        if (candidate == null || candidate.candidate.isBlank()) {
            lock.withLock { remoteCandidatesComplete = true }
            return
        }
        val normalized = if (candidate.address != null && candidate.port != null) {
            candidate
        } else {
            SdpParser.parseCandidateLine(
                rawLine = candidate.candidate,
                sdpMid = candidate.sdpMid,
                sdpMLineIndex = candidate.sdpMLineIndex,
                ufrag = candidate.usernameFragment
            ) ?: throw WebRtcException(
                message = "Invalid ICE candidate '${candidate.candidate}'",
                code = "ERR_WEBRTC_INVALID_CANDIDATE"
            )
        }
        val (shouldStart, permPeerIp) = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) return@withLock false to null
            iceTransport.addRemoteCandidate(normalized)
            val addr = normalized.address
            val port = normalized.port
            if (addr != null && port != null) {
                val candIsRelay = normalized.type == "relay"
                val shouldAdopt = remoteHost == null || (candIsRelay && !selectedRemoteIsRelay)
                if (shouldAdopt) {
                    remoteHost = addr
                    remotePort = port
                    selectedRemoteIsRelay = candIsRelay
                    true to addr
                } else {
                    false to addr
                }
            } else {
                false to null
            }
        }
        if (permPeerIp != null) {
            ensureTurnPermissionIfAllocated(permPeerIp)
        }
        if (shouldStart) {
            maybeStartIceChecks()
        }
    }

    suspend fun addIceCandidateAsync(candidate: RtcIceCandidate?) {
        val driver = browserDriver
        if (driver != null) {
            driver.addIceCandidate(candidate)
            return
        }
        addIceCandidate(candidate)
    }

    fun restartIce() {
        val driver = browserDriver
        if (driver != null) {
            driver.restartIce()
            return
        }
        lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) return@withLock
            localSdpSessionVersion++
            localCheckSucceeded = false
            remoteCheckReceived = false
            iceCheckAttemptCount = 0
        }
        onNegotiationNeeded?.invoke()
    }

    fun getStats(): RtcStatsReport {
        if (browserDriver != null) {
            throw KNodeUnsupportedCapabilityException(
                capability = "RTCPeerConnection.getStats.sync",
                message = "Browser RTCPeerConnection.getStats is async; call getStatsAsync()"
            )
        }
        val now = webRtcCurrentEpochMs().toDouble()
        val entries = LinkedHashMap<String, RtcStatsEntry>()
        val snap = lock.withLock {
            StatsSnapshot(
                bytesSent = bytesSent,
                bytesReceived = bytesReceived,
                packetsSent = packetsSent,
                packetsReceived = packetsReceived,
                messagesSent = messagesSent,
                messagesReceived = messagesReceived,
                iceState = curIceConnectionState.wireValue,
                dtlsState = if (dtlsSession?.isEstablished == true) "connected" else "connecting",
                selectedPair = iceTransport.getSelectedCandidatePair(),
                channels = dataChannelsByKey.values.map { it.channel } + unindexedDataChannels.map { it.channel }
            )
        }
        entries["transport-0"] = RtcStatsEntry(
            id = "transport-0",
            timestampMs = now,
            type = "transport",
            values = mapOf(
                "bytesSent" to snap.bytesSent,
                "bytesReceived" to snap.bytesReceived,
                "packetsSent" to snap.packetsSent,
                "packetsReceived" to snap.packetsReceived,
                "dtlsState" to snap.dtlsState,
                "iceState" to snap.iceState
            )
        )
        snap.selectedPair?.let { pair ->
            entries["candidate-pair-0"] = RtcStatsEntry(
                id = "candidate-pair-0",
                timestampMs = now,
                type = "candidate-pair",
                values = mapOf(
                    "state" to "succeeded",
                    "nominated" to true,
                    "bytesSent" to snap.bytesSent,
                    "bytesReceived" to snap.bytesReceived,
                    "localCandidateId" to "local-0",
                    "remoteCandidateId" to "remote-0"
                )
            )
            entries["local-0"] = RtcStatsEntry(
                id = "local-0",
                timestampMs = now,
                type = "local-candidate",
                values = mapOf(
                    "address" to (pair.local.address ?: ""),
                    "port" to (pair.local.port ?: 0),
                    "protocol" to pair.local.protocol,
                    "candidateType" to (pair.local.type ?: "host")
                )
            )
            entries["remote-0"] = RtcStatsEntry(
                id = "remote-0",
                timestampMs = now,
                type = "remote-candidate",
                values = mapOf(
                    "address" to (pair.remote.address ?: ""),
                    "port" to (pair.remote.port ?: 0),
                    "protocol" to pair.remote.protocol,
                    "candidateType" to (pair.remote.type ?: "host")
                )
            )
        }
        for ((idx, ch) in snap.channels.withIndex()) {
            val chId = "data-channel-${ch.id ?: idx}"
            entries[chId] = RtcStatsEntry(
                id = chId,
                timestampMs = now,
                type = "data-channel",
                values = mapOf(
                    "label" to ch.label,
                    "protocol" to ch.protocol,
                    "dataChannelIdentifier" to (ch.id ?: -1),
                    "state" to ch.readyState.wireValue,
                    "messagesSent" to snap.messagesSent,
                    "messagesReceived" to snap.messagesReceived,
                    "bytesSent" to snap.bytesSent,
                    "bytesReceived" to snap.bytesReceived
                )
            )
        }
        return RtcStatsReport(entries)
    }

    suspend fun getStatsAsync(): RtcStatsReport {
        val driver = browserDriver
        if (driver != null) {
            return driver.getStats()
        }
        return getStats()
    }

    fun close() {
        val driver = browserDriver
        if (driver != null) {
            val alreadyClosed = lock.withLock {
                if (curSignalingState == RtcSignalingState.CLOSED) true
                else {
                    curSignalingState = RtcSignalingState.CLOSED
                    curIceConnectionState = RtcIceConnectionState.CLOSED
                    curConnectionState = RtcPeerConnectionState.CLOSED
                    false
                }
            }
            if (!alreadyClosed) {
                driver.close()
                onInternalClosed?.invoke()
            }
            return
        }
        val closeInfo = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                return@withLock null
            }
            val sendShutdown = sctpState == SctpState.CONNECTED && dtlsSession?.isEstablished == true
            val rTag = remoteSctpTag
            val rCum = remoteCumulativeTsn
            val rSctpPort = remoteSctpPort
            val dtls = dtlsSession
            val rHost = remoteHost
            val rPort = remotePort
            val relayedRoute = turnAllocation?.let { alloc ->
                val mustRelay = currentConfig.iceTransportPolicy == RtcIceTransportPolicy.RELAY || selectedRemoteIsRelay
                if (mustRelay) alloc.serverIp to alloc.serverPort else null
            }
            val allowDirect = currentConfig.iceTransportPolicy != RtcIceTransportPolicy.RELAY
            curSignalingState = RtcSignalingState.CLOSED
            curIceConnectionState = RtcIceConnectionState.CLOSED
            curConnectionState = RtcPeerConnectionState.CLOSED
            sctpState = SctpState.CLOSED
            val sock = socket
            socket = null
            val msgDisp = socketMsgDisposable
            socketMsgDisposable = null
            val errDisp = socketErrDisposable
            socketErrDisposable = null
            val timer = retransmitTimer
            retransmitTimer = null
            gatherTimeoutTimer?.cancel()
            gatherTimeoutTimer = null
            pendingGatherTxs.clear()
            turnAllocation = null
            val channels = (dataChannelsByKey.values.map { it.channel } + unindexedDataChannels.map { it.channel }).toList()
            unackedChunks.clear()
            pendingInboundDatagrams.clear()
            inboundDrainActive = false
            pendingOutboundDatagrams.clear()
            outboundSendActive = false
            CloseInfo(
                sendShutdown = sendShutdown,
                remoteTag = rTag,
                remoteCumTsn = rCum,
                remoteSctpPort = rSctpPort,
                dtlsSession = dtls,
                remoteHost = rHost,
                remotePort = rPort,
                relayedRoute = relayedRoute,
                allowDirect = allowDirect,
                socket = sock,
                msgDisposable = msgDisp,
                errDisposable = errDisp,
                timer = timer,
                channels = channels
            )
        } ?: return

        var deferredSocketClose = false
        if (closeInfo.sendShutdown && closeInfo.remoteHost != null && closeInfo.remotePort > 0) {
            try {
                val pkt = SctpAssociationCodec.encodePacket(
                    sourcePort = DEFAULT_SCTP_PORT,
                    destinationPort = closeInfo.remoteSctpPort,
                    verificationTag = closeInfo.remoteTag,
                    chunks = listOf(SctpAssociationCodec.buildShutdownChunk(closeInfo.remoteCumTsn))
                )
                val encrypted = closeInfo.dtlsSession?.encryptApplicationData(pkt)
                val wirePacket = if (encrypted != null) {
                    if (closeInfo.relayedRoute != null) {
                        StunCodec.buildSendIndication(
                            peerAddress = StunXorAddress(closeInfo.remoteHost, closeInfo.remotePort, family = 1),
                            data = encrypted
                        ) to closeInfo.relayedRoute
                    } else if (closeInfo.allowDirect) {
                        encrypted to (closeInfo.remoteHost to closeInfo.remotePort)
                    } else {
                        null
                    }
                } else {
                    null
                }
                val sock = closeInfo.socket
                if (wirePacket != null && sock != null && !sock.isDisposed) {
                    deferredSocketClose = true
                    eventLoop.withCurrent {
                        sock.send(
                            KNodeBuffer.from(wirePacket.first),
                            port = wirePacket.second.second,
                            address = wirePacket.second.first
                        ).then(
                            onFulfilled = { sock.close() },
                            onRejected = { err ->
                                onIceCandidateError?.invoke(701, err.message ?: "SCTP shutdown send failed", boundHost, boundPort)
                                sock.close()
                            }
                        )
                    }
                }
            } catch (err: KNodeException) {
                onIceCandidateError?.invoke(701, err.message ?: "SCTP shutdown send failed", boundHost, boundPort)
            }
        }

        closeInfo.timer?.cancel()
        closeInfo.msgDisposable?.dispose()
        closeInfo.errDisposable?.dispose()
        if (!deferredSocketClose) {
            closeInfo.socket?.close()
        }

        for (ch in closeInfo.channels) {
            ch.markClosed()
        }
        sctp.updateState("closed")
        iceTransport.updateState(RtcIceConnectionState.CLOSED)
        onSignalingStateChange?.invoke(RtcSignalingState.CLOSED)
        onIceConnectionStateChange?.invoke(RtcIceConnectionState.CLOSED)
        onConnectionStateChange?.invoke(RtcPeerConnectionState.CLOSED)
        onInternalClosed?.invoke()
    }

    private fun ensureCertificate(): RtcCertificate {
        lock.withLock { cachedCertificate }?.let { return it }
        val generated = DtlsCertificateGenerator.generateSync("ECDSA", "P-256")
        return lock.withLock {
            val existing = cachedCertificate
            if (existing != null) existing
            else {
                cachedCertificate = generated
                generated
            }
        }
    }

    private fun ensureDtlsSession(): DtlsTransportSession {
        lock.withLock { dtlsSession }?.let { return it }
        val cert = ensureCertificate()
        val created = DtlsTransportSession(
            localCert = cert,
            onSendDatagram = { bytes -> sendRawDatagram(bytes) },
            onEstablished = { onDtlsEstablished() },
            onApplicationData = { sctpBytes -> handleIncomingSctpPacket(sctpBytes) },
            onError = { _ -> transitionIceAndPeerFailed() }
        )
        return lock.withLock {
            val existing = dtlsSession
            if (existing != null) existing
            else {
                dtlsSession = created
                created
            }
        }
    }

    private fun configureDtlsRoleIfReady() {
        val dtls = ensureDtlsSession()
        val (isClient, fpVal) = lock.withLock {
            val client = when {
                localSetup == "active" -> true
                localSetup == "passive" -> false
                remoteSetup == "active" -> false
                remoteSetup == "passive" -> true
                else -> !isControlling
            }
            dtlsClientRole = client
            client to remoteFingerprintVal
        }
        dtls.configureRemote(isClient = isClient, remoteFingerprint = fpVal)
    }

    private fun buildSdpDocumentLocked(
        cert: RtcCertificate,
        setupRole: String,
        remoteSections: List<SdpMediaSection>?
    ): SdpDocument {
        val sections = ArrayList<SdpMediaSection>()
        val gathered = iceTransport.getLocalCandidates()
        val needsDataChannel = dataChannelsByKey.isNotEmpty() || unindexedDataChannels.isNotEmpty() ||
            transceivers.isEmpty() || (remoteSections?.any { it.kind == "application" } == true)

        if (needsDataChannel) {
            val dcMid = remoteSections?.firstOrNull { it.kind == "application" }?.mid ?: "0"
            sections.add(
                SdpMediaSection(
                    kind = "application",
                    port = 9,
                    protocol = "UDP/DTLS/SCTP",
                    formats = listOf("webrtc-datachannel"),
                    connectionAddress = "0.0.0.0",
                    mid = dcMid,
                    iceUfrag = localUfrag,
                    icePwd = localPwd,
                    iceOptions = listOf("trickle"),
                    fingerprintAlgorithm = cert.fingerprintAlgorithm,
                    fingerprintValue = cert.fingerprint,
                    setup = setupRole,
                    sctpPort = DEFAULT_SCTP_PORT,
                    maxMessageSize = DEFAULT_MAX_MESSAGE_SIZE,
                    candidates = gathered,
                    endOfCandidates = localCandidatesGathered
                )
            )
        }

        for (tr in transceivers) {
            if (tr.stopped) continue
            val isFirstSection = sections.isEmpty()
            sections.add(
                SdpMediaSection(
                    kind = tr.kind,
                    port = 9,
                    protocol = "UDP/TLS/RTP/SAVPF",
                    formats = if (tr.kind == "audio") listOf("111") else listOf("96"),
                    connectionAddress = "0.0.0.0",
                    mid = tr.mid ?: sections.size.toString(),
                    iceUfrag = localUfrag,
                    icePwd = localPwd,
                    iceOptions = listOf("trickle"),
                    fingerprintAlgorithm = cert.fingerprintAlgorithm,
                    fingerprintValue = cert.fingerprint,
                    setup = setupRole,
                    direction = tr.direction,
                    rtcpMux = true,
                    msid = tr.sender.track?.let { "stream-${tr.mid} ${it.id}" },
                    rtpmaps = if (tr.kind == "audio") listOf("111 opus/48000/2") else listOf("96 VP8/90000"),
                    candidates = if (isFirstSection) gathered else emptyList(),
                    endOfCandidates = if (isFirstSection) localCandidatesGathered else false
                )
            )
        }

        return SdpDocument(
            sessionId = localSdpSessionId,
            sessionVersion = localSdpSessionVersion,
            originAddress = boundHost,
            bundleMids = sections.mapIndexed { i, s -> s.mid ?: i.toString() },
            mediaSections = sections
        )
    }

    private fun ensureSocketBoundAndGather() {
        ensureWebRtcKNodeModulesRegistered()
        val sockToBind = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED || localCandidatesGathered || bindInProgress) {
                return@withLock null
            }
            bindInProgress = true
            curIceGatheringState = RtcIceGatheringState.GATHERING
            val created = socket ?: eventLoop.withCurrent {
                KNodeDgram.createSocket(KNodeDgramSocketType.UDP4)
            }
            if (socket == null) {
                socket = created
                socketMsgDisposable = created.onMessage { buf, rinfo ->
                    handleIncomingDatagram(buf.toByteArray(), rinfo.address, rinfo.port)
                }
                socketErrDisposable = created.onError { err ->
                    onIceCandidateError?.invoke(701, err.message ?: "UDP socket error", boundHost, boundPort)
                }
            }
            created
        } ?: return

        iceTransport.updateGatheringState(RtcIceGatheringState.GATHERING)
        onIceGatheringStateChange?.invoke(RtcIceGatheringState.GATHERING)

        eventLoop.withCurrent {
            sockToBind.bind(0, currentConfig.localBindAddress).then { bound ->
                val hostAddrs = resolveHostCandidateAddresses(currentConfig.localBindAddress, bound.address)
                val primaryHost = hostAddrs.firstOrNull() ?: currentConfig.localBindAddress
                val firstMid = lock.withLock {
                    val desc = pendLocalDesc ?: curLocalDesc
                    if (desc != null) {
                        SdpParser.parse(desc.sdp).mediaSections.firstOrNull()?.mid ?: "0"
                    } else {
                        "0"
                    }
                }
                val policy = lock.withLock { currentConfig.iceTransportPolicy }
                val emittedHostCands = ArrayList<RtcIceCandidate>()
                if (policy == RtcIceTransportPolicy.ALL) {
                    for ((idx, addr) in hostAddrs.withIndex()) {
                        val foundation = (idx + 1).toString()
                        val priority = (2_122_260_223L - idx).coerceAtLeast(1L)
                        val hostCandStr = SdpParser.formatHostCandidateString(
                            foundation = foundation,
                            component = 1,
                            protocol = "udp",
                            priority = priority,
                            address = addr,
                            port = bound.port
                        )
                        emittedHostCands.add(
                            RtcIceCandidate(
                                candidate = hostCandStr,
                                sdpMid = firstMid,
                                sdpMLineIndex = 0,
                                usernameFragment = localUfrag,
                                foundation = foundation,
                                component = 1,
                                protocol = "udp",
                                priority = priority,
                                address = addr,
                                port = bound.port,
                                type = "host"
                            )
                        )
                    }
                }

                val endpoints = parseIceServerEndpoints(lock.withLock { currentConfig.iceServers })
                    .filter { ep ->
                        ep.scheme == "turn" || (ep.scheme == "stun" && policy == RtcIceTransportPolicy.ALL)
                    }

                val txsToRun = ArrayList<PendingGatherTx>()
                val closedNow = lock.withLock {
                    bindInProgress = false
                    if (curSignalingState == RtcSignalingState.CLOSED) {
                        true
                    } else {
                        boundHost = primaryHost
                        boundPort = bound.port
                        for (cand in emittedHostCands) {
                            iceTransport.addLocalCandidate(cand)
                            appendCandidateToLocalDescriptionLocked(cand)
                        }
                        if (endpoints.isEmpty()) {
                            localCandidatesGathered = true
                            curIceGatheringState = RtcIceGatheringState.COMPLETE
                        } else {
                            endpoints.forEachIndexed { idx, ep ->
                                val txId = StunCodec.generateTransactionId()
                                val tx = PendingGatherTx(
                                    kind = if (ep.scheme == "turn") GatherTxKind.TURN_ALLOCATE else GatherTxKind.STUN_BINDING,
                                    txId = txId,
                                    endpoint = ep,
                                    firstMid = firstMid,
                                    localHost = primaryHost,
                                    localPort = bound.port,
                                    foundation = (emittedHostCands.size + idx + 1).toString()
                                )
                                pendingGatherTxs[txKey(txId)] = tx
                                txsToRun.add(tx)
                            }
                            gatherTimeoutTimer?.cancel()
                            gatherTimeoutTimer = eventLoop.setTimeout(GATHER_TIMEOUT_MS) {
                                handleIceGatherTimeout()
                            }
                        }
                        false
                    }
                }
                if (!closedNow) {
                    for (cand in emittedHostCands) {
                        onIceCandidate?.invoke(cand)
                    }
                    if (txsToRun.isEmpty()) {
                        iceTransport.updateGatheringState(RtcIceGatheringState.COMPLETE)
                        onIceCandidate?.invoke(null)
                        onIceGatheringStateChange?.invoke(RtcIceGatheringState.COMPLETE)
                        maybeStartIceChecks()
                    } else {
                        dispatchIceServerGatherRequests(txsToRun)
                    }
                }
            }.catchError { err ->
                lock.withLock {
                    bindInProgress = false
                    curIceGatheringState = RtcIceGatheringState.COMPLETE
                }
                onIceCandidateError?.invoke(701, err.message ?: "UDP bind failed", boundHost, 0)
                onIceGatheringStateChange?.invoke(RtcIceGatheringState.COMPLETE)
            }
        }
    }

    private fun resolveHostCandidateAddresses(bindAddress: String, actualAddress: String): List<String> {
        val normBind = bindAddress.trim()
        if (normBind != "0.0.0.0" && normBind != "::" && normBind.isNotEmpty()) {
            val resolved = if (actualAddress == "0.0.0.0" || actualAddress.isBlank()) normBind else actualAddress
            return listOf(resolved)
        }
        val discovered = ArrayList<String>()
        val ifaces = KNodeOs.networkInterfaces()
        for (entries in ifaces.values) {
            for (info in entries) {
                if (info.internal) continue
                val addr = info.address.trim()
                if (addr.isEmpty() || addr.startsWith("127.") || addr == "0.0.0.0") continue
                if (isIpv4Literal(addr) && addr !in discovered) {
                    discovered.add(addr)
                }
            }
        }
        if (discovered.isNotEmpty()) {
            return discovered
        }
        val fallback = actualAddress.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "127.0.0.1"
        return listOf(fallback)
    }

    private fun parseIceServerEndpoints(servers: List<RtcIceServer>): List<IceServerEndpoint> {
        val out = ArrayList<IceServerEndpoint>()
        for (server in servers) {
            for (rawUrl in server.urls) {
                val parsed = parseIceUri(rawUrl, server.username, server.credential)
                if (parsed != null) {
                    out.add(parsed)
                }
            }
        }
        return out
    }

    private fun parseIceUri(rawUrl: String, username: String?, credential: String?): IceServerEndpoint? {
        val trimmed = rawUrl.trim()
        val colon = trimmed.indexOf(':')
        if (colon <= 0) return null
        val scheme = trimmed.substring(0, colon).lowercase()
        if (scheme != "stun" && scheme != "turn") return null
        var rest = trimmed.substring(colon + 1)
        val qIdx = rest.indexOf('?')
        if (qIdx >= 0) {
            val query = rest.substring(qIdx + 1).lowercase()
            rest = rest.substring(0, qIdx)
            if ("transport=tcp" in query) return null
        }
        if (rest.startsWith("//")) rest = rest.substring(2)
        val lastColon = rest.lastIndexOf(':')
        val (host, port) = if (lastColon > 0 && !rest.endsWith("]")) {
            val h = rest.substring(0, lastColon).trim('[', ']')
            val p = rest.substring(lastColon + 1).toIntOrNull() ?: return null
            h to p
        } else {
            rest.trim('[', ']') to 3478
        }
        if (host.isEmpty() || port !in 1..65535) return null
        return IceServerEndpoint(
            scheme = scheme,
            host = host,
            port = port,
            username = username,
            credential = credential
        )
    }

    private fun dispatchIceServerGatherRequests(txs: List<PendingGatherTx>) {
        for (tx in txs) {
            val host = tx.endpoint.host
            if (isIpv4Literal(host)) {
                sendGatherTxPacket(tx, host)
            } else {
                eventLoop.withCurrent {
                    KNodeDns.lookup(host, KNodeDnsLookupOptions(family = 4)).then { results ->
                        val resolvedIp = results.firstOrNull { isIpv4Literal(it.address) }?.address
                        if (resolvedIp != null) {
                            sendGatherTxPacket(tx, resolvedIp)
                        } else {
                            completeGatherTx(tx, error = "Unable to resolve ICE server '$host'")
                        }
                    }.catchError { err ->
                        completeGatherTx(tx, error = err.message ?: "DNS lookup failed for '$host'")
                    }
                }
            }
        }
    }

    private fun sendGatherTxPacket(tx: PendingGatherTx, serverIp: String) {
        val closed = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED || tx.done) {
                true
            } else {
                tx.serverIp = serverIp
                false
            }
        }
        if (closed) return
        val pkt = when (tx.kind) {
            GatherTxKind.STUN_BINDING -> StunCodec.buildBindingRequest(
                transactionId = tx.txId,
                includeFingerprint = true
            )
            GatherTxKind.TURN_ALLOCATE -> StunCodec.buildAllocateRequest(
                transactionId = tx.txId,
                requestedTransport = StunCodec.TRANSPORT_UDP
            )
        }
        sendRawDatagramTo(pkt, serverIp, tx.endpoint.port)
    }

    private fun handleIceGatherTimeout() {
        val timedOut = lock.withLock {
            gatherTimeoutTimer = null
            if (curSignalingState == RtcSignalingState.CLOSED || localCandidatesGathered) {
                return@withLock emptyList<PendingGatherTx>()
            }
            val pending = pendingGatherTxs.values.filter { !it.done }
            for (tx in pending) {
                tx.done = true
            }
            pendingGatherTxs.clear()
            localCandidatesGathered = true
            curIceGatheringState = RtcIceGatheringState.COMPLETE
            pending
        }
        if (timedOut.isEmpty()) return
        for (tx in timedOut) {
            onIceCandidateError?.invoke(
                701,
                "ICE gathering timed out for ${tx.endpoint.scheme}:${tx.endpoint.host}:${tx.endpoint.port}",
                tx.localHost,
                tx.localPort
            )
        }
        iceTransport.updateGatheringState(RtcIceGatheringState.COMPLETE)
        onIceCandidate?.invoke(null)
        onIceGatheringStateChange?.invoke(RtcIceGatheringState.COMPLETE)
        maybeStartIceChecks()
    }

    private fun completeGatherTx(tx: PendingGatherTx, error: String? = null) {
        val finishNow = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED || tx.done) {
                return@withLock false
            }
            tx.done = true
            val allDone = pendingGatherTxs.values.all { it.done }
            if (allDone && !localCandidatesGathered) {
                pendingGatherTxs.clear()
                gatherTimeoutTimer?.cancel()
                gatherTimeoutTimer = null
                localCandidatesGathered = true
                curIceGatheringState = RtcIceGatheringState.COMPLETE
                true
            } else {
                false
            }
        }
        if (error != null) {
            onIceCandidateError?.invoke(701, error, tx.localHost, tx.localPort)
        }
        if (finishNow) {
            iceTransport.updateGatheringState(RtcIceGatheringState.COMPLETE)
            onIceCandidate?.invoke(null)
            onIceGatheringStateChange?.invoke(RtcIceGatheringState.COMPLETE)
            maybeStartIceChecks()
        }
    }

    private fun ensureTurnPermissionIfAllocated(peerIp: String) {
        val permReq = lock.withLock {
            val alloc = turnAllocation ?: return@withLock null
            if (peerIp in alloc.permittedIps || peerIp in alloc.pendingPermTxIds.values) {
                return@withLock null
            }
            val txId = StunCodec.generateTransactionId()
            alloc.pendingPermTxIds[txKey(txId)] = peerIp
            val pkt = StunCodec.buildCreatePermissionRequest(
                transactionId = txId,
                peerAddresses = listOf(StunXorAddress(peerIp, 0, family = 1)),
                username = alloc.username,
                realm = alloc.realm,
                nonce = alloc.nonce,
                integrityKey = alloc.longTermKey
            )
            Triple(pkt, alloc.serverIp, alloc.serverPort)
        } ?: return
        sendRawDatagramTo(permReq.first, permReq.second, permReq.third)
    }

    private fun appendCandidateToLocalDescriptionLocked(candidate: RtcIceCandidate) {
        val target = pendLocalDesc ?: curLocalDesc ?: return
        val doc = SdpParser.parse(target.sdp)
        if (doc.mediaSections.isEmpty()) return
        val updatedSections = doc.mediaSections.mapIndexed { idx, sec ->
            if (idx == 0) {
                val nextCands = if (sec.candidates.any { it.candidate == candidate.candidate }) {
                    sec.candidates
                } else {
                    sec.candidates + candidate
                }
                sec.copy(candidates = nextCands, endOfCandidates = true)
            } else {
                sec
            }
        }
        val updatedDesc = target.copy(sdp = doc.copy(mediaSections = updatedSections).toSdpString())
        if (pendLocalDesc != null) {
            pendLocalDesc = updatedDesc
        } else {
            curLocalDesc = updatedDesc
        }
    }

    private fun maybeStartIceChecks() {
        val (ready, iceChanged, connChanged) = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED ||
                boundPort <= 0 ||
                remoteHost == null ||
                remotePort <= 0 ||
                remoteUfrag.isEmpty() ||
                remotePwd.isEmpty() ||
                (currentConfig.iceTransportPolicy == RtcIceTransportPolicy.RELAY && turnAllocation == null)
            ) {
                return@withLock Triple(false, false, false)
            }
            var iceCh = false
            var connCh = false
            if (curIceConnectionState == RtcIceConnectionState.NEW) {
                curIceConnectionState = RtcIceConnectionState.CHECKING
                iceCh = true
            }
            if (curConnectionState == RtcPeerConnectionState.NEW) {
                curConnectionState = RtcPeerConnectionState.CONNECTING
                connCh = true
            }
            ensureRetransmitTimerLocked()
            Triple(true, iceCh, connCh)
        }
        if (iceChanged) {
            iceTransport.updateState(RtcIceConnectionState.CHECKING)
            onIceConnectionStateChange?.invoke(RtcIceConnectionState.CHECKING)
        }
        if (connChanged) {
            onConnectionStateChange?.invoke(RtcPeerConnectionState.CONNECTING)
        }
        if (ready) {
            sendStunBindingCheck()
        }
    }

    private fun ensureRetransmitTimerLocked() {
        if (retransmitTimer != null || curSignalingState == RtcSignalingState.CLOSED) return
        retransmitTimer = eventLoop.setInterval(RETRANSMIT_TICK_MS) {
            tickPeriodicProtocolWork()
        }
    }

    private fun sendStunBindingCheck() {
        val reqInfo = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED || localCheckSucceeded) return@withLock null
            if (currentConfig.iceTransportPolicy == RtcIceTransportPolicy.RELAY && turnAllocation == null) {
                return@withLock null
            }
            val rHost = remoteHost ?: return@withLock null
            val rPort = remotePort
            if (rPort <= 0 || remoteUfrag.isEmpty() || remotePwd.isEmpty()) return@withLock null
            val txId = pendingStunTxId ?: StunCodec.generateTransactionId().also { pendingStunTxId = it }
            iceCheckAttemptCount++
            val pkt = StunCodec.buildBindingRequest(
                transactionId = txId,
                username = "$remoteUfrag:$localUfrag",
                priority = 1_853_824_767L,
                useCandidate = isControlling,
                iceControlling = if (isControlling) iceTieBreaker else null,
                iceControlled = if (!isControlling) iceTieBreaker else null,
                integrityKey = remotePwd.encodeToByteArray(),
                includeFingerprint = true
            )
            Triple(pkt, rHost, rPort)
        } ?: return

        sendPeerDatagram(reqInfo.first, reqInfo.second, reqInfo.third)
    }

    private fun handleIncomingDatagram(bytes: ByteArray, srcAddr: String, srcPort: Int) {
        if (bytes.isEmpty()) return
        val shouldDrain = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                false
            } else {
                bytesReceived += bytes.size.toLong()
                packetsReceived++
                pendingInboundDatagrams.addLast(InboundDatagram(bytes, srcAddr, srcPort))
                if (inboundDrainActive) {
                    false
                } else {
                    inboundDrainActive = true
                    true
                }
            }
        }
        if (!shouldDrain) return

        while (true) {
            val next = lock.withLock {
                if (curSignalingState == RtcSignalingState.CLOSED || pendingInboundDatagrams.isEmpty()) {
                    pendingInboundDatagrams.clear()
                    inboundDrainActive = false
                    null
                } else {
                    pendingInboundDatagrams.removeFirst()
                }
            } ?: break

            dispatchInboundPayload(next.bytes, next.srcAddr, next.srcPort, viaTurnRelay = false)
        }
    }

    private fun dispatchInboundPayload(bytes: ByteArray, srcAddr: String, srcPort: Int, viaTurnRelay: Boolean) {
        if (StunCodec.isStunPacket(bytes)) {
            handleStunPacket(bytes, srcAddr, srcPort, viaTurnRelay)
        } else if (DtlsTransportSession.isDtlsPacket(bytes)) {
            val allowDirect = viaTurnRelay || lock.withLock {
                currentConfig.iceTransportPolicy != RtcIceTransportPolicy.RELAY
            }
            if (!allowDirect) return
            configureDtlsRoleIfReady()
            ensureDtlsSession().receiveDatagram(bytes)
        }
    }

    private fun handleStunPacket(bytes: ByteArray, srcAddr: String, srcPort: Int, viaTurnRelay: Boolean) {
        val peek = StunCodec.parse(bytes, integrityKey = null) ?: return
        val key = txKey(peek.transactionId)

        val gatherTx = lock.withLock { pendingGatherTxs[key] }
        if (gatherTx != null) {
            handleGatherTransactionResponse(gatherTx, peek, srcAddr, srcPort)
            return
        }

        if (peek.messageType == StunCodec.TYPE_DATA_INDICATION) {
            val inner = peek.data ?: return
            val peerAddr = peek.xorPeerAddress?.address ?: srcAddr
            val peerPort = peek.xorPeerAddress?.port ?: srcPort
            dispatchInboundPayload(inner, peerAddr, peerPort, viaTurnRelay = true)
            return
        }

        if (peek.messageType == StunCodec.TYPE_CREATE_PERMISSION_RESPONSE) {
            lock.withLock {
                val alloc = turnAllocation ?: return@withLock
                val peerIp = alloc.pendingPermTxIds.remove(key)
                if (peerIp != null) {
                    alloc.permittedIps.add(peerIp)
                }
            }
            return
        }

        val allowDirect = viaTurnRelay || lock.withLock {
            currentConfig.iceTransportPolicy != RtcIceTransportPolicy.RELAY
        }
        if (!allowDirect) return

        if (peek.isRequest && peek.messageType == StunCodec.TYPE_BINDING_REQUEST) {
            val localKey = localPwd.encodeToByteArray()
            val verified = StunCodec.parse(bytes, integrityKey = localKey) ?: return
            if (verified.messageIntegrityValid == false || verified.fingerprintValid == false) return
            val response = StunCodec.buildBindingResponse(
                transactionId = verified.transactionId,
                xorMappedAddress = StunXorAddress(srcAddr, srcPort, family = 1),
                integrityKey = localKey,
                includeFingerprint = true
            )
            sendPeerDatagram(response, srcAddr, srcPort)

            val (shouldTriggerCheck, permIp) = lock.withLock {
                if (remoteHost == null) {
                    remoteHost = srcAddr
                    remotePort = srcPort
                }
                remoteCheckReceived = true
                (!localCheckSucceeded) to srcAddr
            }
            ensureTurnPermissionIfAllocated(permIp)
            if (shouldTriggerCheck) {
                maybeStartIceChecks()
            }
        } else if (peek.isSuccessResponse && peek.messageType == StunCodec.TYPE_BINDING_RESPONSE) {
            val rKey = lock.withLock { remotePwd.encodeToByteArray() }
            if (rKey.isEmpty()) return
            val verified = StunCodec.parse(bytes, integrityKey = rKey) ?: return
            if (verified.messageIntegrityValid == false || verified.fingerprintValid == false) return

            val stateTransition = lock.withLock {
                val expectedTx = pendingStunTxId
                if (expectedTx == null || !expectedTx.contentEquals(verified.transactionId)) {
                    return@withLock null
                }
                val wasAlreadyConnected = localCheckSucceeded
                localCheckSucceeded = true
                val iceChanged = curIceConnectionState != RtcIceConnectionState.CONNECTED
                curIceConnectionState = RtcIceConnectionState.CONNECTED
                val localCand = if (currentConfig.iceTransportPolicy == RtcIceTransportPolicy.RELAY) {
                    iceTransport.getLocalCandidates().firstOrNull { it.type == "relay" }
                } else {
                    iceTransport.getLocalCandidates().firstOrNull()
                }
                val remoteCand = iceTransport.getRemoteCandidates().firstOrNull {
                    it.address == srcAddr && it.port == srcPort
                } ?: iceTransport.getRemoteCandidates().firstOrNull()
                    ?: RtcIceCandidate(
                        candidate = SdpParser.formatHostCandidateString("1", 1, "udp", 2_122_260_223L, srcAddr, srcPort),
                        address = srcAddr,
                        port = srcPort,
                        type = "host"
                    )
                val pair = if (localCand != null) RtcIceCandidatePair(localCand, remoteCand) else null
                Triple(wasAlreadyConnected, iceChanged, pair)
            } ?: return

            stateTransition.third?.let { iceTransport.updateSelectedPair(it) }
            if (stateTransition.second) {
                iceTransport.updateState(RtcIceConnectionState.CONNECTED)
                onIceConnectionStateChange?.invoke(RtcIceConnectionState.CONNECTED)
            }
            if (!stateTransition.first) {
                configureDtlsRoleIfReady()
                ensureDtlsSession().startIfReady()
            }
        }
    }

    private fun handleGatherTransactionResponse(
        tx: PendingGatherTx,
        peek: StunMessage,
        srcAddr: String,
        srcPort: Int
    ) {
        when (tx.kind) {
            GatherTxKind.STUN_BINDING -> {
                if (peek.isErrorResponse) {
                    completeGatherTx(tx, error = "STUN binding failed (${peek.errorCode ?: 0})")
                    return
                }
                val mapped = peek.xorMappedAddress ?: peek.mappedAddress
                if (mapped == null) {
                    completeGatherTx(tx, error = "STUN response missing XOR-MAPPED-ADDRESS")
                    return
                }
                val srflxStr = SdpParser.formatSrflxCandidateString(
                    foundation = tx.foundation,
                    component = 1,
                    protocol = "udp",
                    priority = 1_686_052_607L,
                    address = mapped.address,
                    port = mapped.port,
                    relatedAddress = tx.localHost,
                    relatedPort = tx.localPort
                )
                val srflxCand = RtcIceCandidate(
                    candidate = srflxStr,
                    sdpMid = tx.firstMid,
                    sdpMLineIndex = 0,
                    usernameFragment = localUfrag,
                    foundation = tx.foundation,
                    component = 1,
                    protocol = "udp",
                    priority = 1_686_052_607L,
                    address = mapped.address,
                    port = mapped.port,
                    type = "srflx",
                    relatedAddress = tx.localHost,
                    relatedPort = tx.localPort
                )
                val emit = lock.withLock {
                    if (curSignalingState != RtcSignalingState.CLOSED &&
                        currentConfig.iceTransportPolicy == RtcIceTransportPolicy.ALL
                    ) {
                        iceTransport.addLocalCandidate(srflxCand)
                        appendCandidateToLocalDescriptionLocked(srflxCand)
                        true
                    } else {
                        false
                    }
                }
                if (emit) {
                    onIceCandidate?.invoke(srflxCand)
                }
                completeGatherTx(tx)
            }
            GatherTxKind.TURN_ALLOCATE -> {
                if (peek.isErrorResponse) {
                    val realm = peek.realm
                    val nonce = peek.nonce
                    val user = tx.endpoint.username
                    val cred = tx.endpoint.credential
                    if ((peek.errorCode == 401 || peek.errorCode == 438) &&
                        !tx.authenticatedRetry &&
                        realm != null &&
                        nonce != null &&
                        user != null &&
                        cred != null
                    ) {
                        val ltKey = StunCodec.computeLongTermKey(user, realm, cred)
                        val nextTxId = StunCodec.generateTransactionId()
                        val serverIp = lock.withLock {
                            pendingGatherTxs.remove(txKey(tx.txId))
                            tx.authenticatedRetry = true
                            tx.txId = nextTxId
                            tx.realm = realm
                            tx.nonce = nonce
                            tx.longTermKey = ltKey
                            pendingGatherTxs[txKey(nextTxId)] = tx
                            tx.serverIp ?: srcAddr
                        }
                        val authAlloc = StunCodec.buildAllocateRequest(
                            transactionId = nextTxId,
                            requestedTransport = StunCodec.TRANSPORT_UDP,
                            username = user,
                            realm = realm,
                            nonce = nonce,
                            integrityKey = ltKey
                        )
                        sendRawDatagramTo(authAlloc, serverIp, tx.endpoint.port)
                        return
                    }
                    completeGatherTx(tx, error = "TURN allocation failed (${peek.errorCode ?: 0})")
                    return
                }
                val user = tx.endpoint.username
                val cred = tx.endpoint.credential
                val realm = peek.realm ?: lock.withLock { tx.realm }
                val activeNonce = peek.nonce ?: lock.withLock { tx.nonce }
                val cachedKey = lock.withLock { tx.longTermKey }
                val activeKey = cachedKey ?: if (user != null && cred != null && realm != null) {
                    StunCodec.computeLongTermKey(user, realm, cred)
                } else {
                    null
                }
                val relayed = peek.xorRelayedAddress
                if (relayed == null) {
                    completeGatherTx(tx, error = "TURN Allocate response missing XOR-RELAYED-ADDRESS")
                    return
                }
                val mapped = peek.xorMappedAddress
                val serverIp = lock.withLock { tx.serverIp ?: srcAddr }
                val relayStr = SdpParser.formatRelayCandidateString(
                    foundation = tx.foundation,
                    component = 1,
                    protocol = "udp",
                    priority = 16_777_215L,
                    address = relayed.address,
                    port = relayed.port,
                    relatedAddress = mapped?.address ?: tx.localHost,
                    relatedPort = mapped?.port ?: tx.localPort
                )
                val relayCand = RtcIceCandidate(
                    candidate = relayStr,
                    sdpMid = tx.firstMid,
                    sdpMLineIndex = 0,
                    usernameFragment = localUfrag,
                    foundation = tx.foundation,
                    component = 1,
                    protocol = "udp",
                    priority = 16_777_215L,
                    address = relayed.address,
                    port = relayed.port,
                    type = "relay",
                    relatedAddress = mapped?.address ?: tx.localHost,
                    relatedPort = mapped?.port ?: tx.localPort
                )
                val (emit, existingRemoteIp) = lock.withLock {
                    if (curSignalingState == RtcSignalingState.CLOSED) {
                        false to null
                    } else {
                        turnAllocation = TurnAllocation(
                            serverIp = serverIp,
                            serverPort = srcPort,
                            relayedAddress = relayed,
                            username = user,
                            realm = realm,
                            nonce = activeNonce,
                            longTermKey = activeKey
                        )
                        iceTransport.addLocalCandidate(relayCand)
                        appendCandidateToLocalDescriptionLocked(relayCand)
                        true to remoteHost
                    }
                }
                if (existingRemoteIp != null) {
                    ensureTurnPermissionIfAllocated(existingRemoteIp)
                }
                if (emit) {
                    onIceCandidate?.invoke(relayCand)
                }
                completeGatherTx(tx)
            }
        }
    }

    private fun onDtlsEstablished() {
        val (startSctp, peerConnectedNow) = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) return@withLock false to false
            val connChanged = curConnectionState != RtcPeerConnectionState.CONNECTED
            curConnectionState = RtcPeerConnectionState.CONNECTED
            val needInit = dtlsClientRole && sctpState == SctpState.IDLE
            if (needInit) {
                sctpState = SctpState.INIT_SENT
                val initChunk = SctpAssociationCodec.buildInitChunk(
                    initiateTag = localSctpTag,
                    advertisedRwnd = SCTP_ARWND,
                    outboundStreams = 65_535,
                    inboundStreams = 65_535,
                    initialTsn = nextOutboundTsn
                )
                cachedInitChunk = initChunk
            }
            ensureRetransmitTimerLocked()
            needInit to connChanged
        }

        if (peerConnectedNow) {
            onConnectionStateChange?.invoke(RtcPeerConnectionState.CONNECTED)
        }
        if (startSctp) {
            val chunk = lock.withLock { cachedInitChunk }
            if (chunk != null) {
                sendSctpPacket(verificationTag = 0L, chunks = listOf(chunk))
            }
        }
    }

    private fun handleIncomingSctpPacket(bytes: ByteArray) {
        val pkt = SctpAssociationCodec.decodePacket(bytes) ?: return
        if (!pkt.checksumValid) return

        for (chunk in pkt.chunks) {
            when (chunk.type) {
                SctpAssociationCodec.CHUNK_INIT -> handleSctpInit(chunk)
                SctpAssociationCodec.CHUNK_INIT_ACK -> handleSctpInitAck(chunk)
                SctpAssociationCodec.CHUNK_COOKIE_ECHO -> handleSctpCookieEcho()
                SctpAssociationCodec.CHUNK_COOKIE_ACK -> handleSctpCookieAck()
                SctpAssociationCodec.CHUNK_DATA -> handleSctpData(chunk)
                SctpAssociationCodec.CHUNK_SACK -> handleSctpSack(chunk)
                SctpAssociationCodec.CHUNK_FORWARD_TSN -> handleSctpForwardTsn(chunk)
                CHUNK_RE_CONFIG -> handleSctpReconfig(chunk)
                SctpAssociationCodec.CHUNK_SHUTDOWN -> handleSctpShutdown()
            }
        }
    }

    private fun handleSctpInit(chunk: SctpChunk) {
        val fields = SctpAssociationCodec.parseInitFields(chunk.value) ?: return
        val reply = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) return@withLock null
            remoteSctpTag = fields.initiateTag
            remoteCumulativeTsn = (fields.initialTsn - 1L) and 0xFFFF_FFFFL
            val cookie = KNodeCrypto.randomBytes(16).toByteArray()
            val ack = SctpAssociationCodec.buildInitAckChunk(
                initiateTag = localSctpTag,
                advertisedRwnd = SCTP_ARWND,
                outboundStreams = 65_535,
                inboundStreams = 65_535,
                initialTsn = nextOutboundTsn,
                stateCookie = cookie
            )
            fields.initiateTag to ack
        } ?: return
        sendSctpPacket(verificationTag = reply.first, chunks = listOf(reply.second))
    }

    private fun handleSctpInitAck(chunk: SctpChunk) {
        val fields = SctpAssociationCodec.parseInitFields(chunk.value) ?: return
        val cookie = SctpAssociationCodec.extractStateCookieFromInitAck(chunk.value) ?: return
        val echoInfo = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) return@withLock null
            if (sctpState == SctpState.CONNECTED) return@withLock null
            remoteSctpTag = fields.initiateTag
            remoteCumulativeTsn = (fields.initialTsn - 1L) and 0xFFFF_FFFFL
            val echo = SctpAssociationCodec.buildCookieEchoChunk(cookie)
            cachedCookieEchoChunk = echo
            sctpState = SctpState.COOKIE_ECHO_SENT
            fields.initiateTag to echo
        } ?: return
        sendSctpPacket(verificationTag = echoInfo.first, chunks = listOf(echoInfo.second))
    }

    private fun handleSctpCookieEcho() {
        val (vtag, becameConnected) = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) return@withLock 0L to false
            val firstConnect = sctpState != SctpState.CONNECTED
            sctpState = SctpState.CONNECTED
            remoteSctpTag to firstConnect
        }
        if (vtag != 0L) {
            sendSctpPacket(verificationTag = vtag, chunks = listOf(SctpAssociationCodec.buildCookieAckChunk()))
        }
        if (becameConnected) {
            onSctpConnected()
        }
    }

    private fun handleSctpCookieAck() {
        val becameConnected = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED || sctpState == SctpState.CONNECTED) {
                false
            } else {
                sctpState = SctpState.CONNECTED
                true
            }
        }
        if (becameConnected) {
            onSctpConnected()
        }
    }

    private fun onSctpConnected() {
        sctp.updateState("connected")
        val pendingChannels = lock.withLock {
            val all = ArrayList<DataChannelState>()
            all.addAll(unindexedDataChannels)
            all.addAll(dataChannelsByKey.values.filter { !it.dcepOpenSent && it.channel.readyState == RtcDataChannelState.CONNECTING })
            all
        }
        for (dcState in pendingChannels) {
            openDataChannelOverSctp(dcState)
        }
    }

    private fun openDataChannelOverSctp(dcState: DataChannelState) {
        val ch = dcState.channel
        val streamId = lock.withLock {
            if (dcState.dcepOpenSent || curSignalingState == RtcSignalingState.CLOSED) return@withLock null
            val existingId = ch.id
            val resolvedId = if (existingId != null) {
                existingId
            } else {
                val allocated = allocateStreamIdLocked()
                ch.assignIdIfAbsent(allocated)
                unindexedDataChannels.remove(dcState)
                dataChannelsByKey[allocated] = dcState
                allocated
            }
            dcState.dcepOpenSent = true
            resolvedId
        } ?: return

        if (ch.negotiated) {
            ch.notifyOpen()
            return
        }

        val dcepBytes = SctpAssociationCodec.encodeDcepOpen(
            label = ch.label,
            protocol = ch.protocol,
            ordered = ch.ordered,
            maxPacketLifeTime = ch.maxPacketLifeTime,
            maxRetransmits = ch.maxRetransmits
        )
        sendDataChunk(
            streamId = streamId,
            ppid = SctpAssociationCodec.PPID_DCEP,
            userData = dcepBytes,
            unordered = false,
            channel = null
        )
    }

    private fun allocateStreamIdLocked(): Int {
        while (true) {
            val candidate = if (dtlsClientRole) {
                val id = nextEvenStreamId
                nextEvenStreamId += 2
                id
            } else {
                val id = nextOddStreamId
                nextOddStreamId += 2
                id
            }
            if (candidate !in dataChannelsByKey) {
                return candidate
            }
        }
    }

    private fun handleSctpData(chunk: SctpChunk) {
        val data = SctpAssociationCodec.parseDataChunk(chunk) ?: return
        val (cumTsn, vtag, implicitlyConnected) = lock.withLock {
            val implicit = if (sctpState == SctpState.COOKIE_ECHO_SENT) {
                sctpState = SctpState.CONNECTED
                true
            } else {
                false
            }
            if (data.tsn > remoteCumulativeTsn) {
                remoteCumulativeTsn = data.tsn
            }
            Triple(remoteCumulativeTsn, remoteSctpTag, implicit)
        }
        if (implicitlyConnected) {
            onSctpConnected()
        }
        if (vtag != 0L) {
            sendSctpPacket(
                verificationTag = vtag,
                chunks = listOf(SctpAssociationCodec.buildSackChunk(cumTsn, SCTP_ARWND))
            )
        }

        if (data.ppid == SctpAssociationCodec.PPID_DCEP) {
            handleDcepMessage(data.streamId, data.userData)
            return
        }

        val readyToDeliver = lock.withLock {
            val st = dataChannelsByKey[data.streamId] ?: return@withLock emptyList<QueuedInboundData>()
            if (data.unordered) {
                listOf(QueuedInboundData(data.streamSequence, data.ppid, data.userData))
            } else if (data.streamSequence == st.nextInboundStreamSeq) {
                val out = ArrayList<QueuedInboundData>()
                out.add(QueuedInboundData(data.streamSequence, data.ppid, data.userData))
                st.nextInboundStreamSeq = (st.nextInboundStreamSeq + 1) and 0xFFFF
                while (true) {
                    val idx = st.reorderBuffer.indexOfFirst { it.streamSeq == st.nextInboundStreamSeq }
                    if (idx < 0) break
                    out.add(st.reorderBuffer.removeAt(idx))
                    st.nextInboundStreamSeq = (st.nextInboundStreamSeq + 1) and 0xFFFF
                }
                out
            } else if (data.streamSequence > st.nextInboundStreamSeq) {
                st.reorderBuffer.add(QueuedInboundData(data.streamSequence, data.ppid, data.userData))
                emptyList()
            } else {
                emptyList()
            }
        }

        val ch = lock.withLock { dataChannelsByKey[data.streamId]?.channel } ?: return
        for (msg in readyToDeliver) {
            lock.withLock { messagesReceived++ }
            when (msg.ppid) {
                SctpAssociationCodec.PPID_STRING -> ch.deliverTextMessage(msg.userData.decodeToString())
                SctpAssociationCodec.PPID_STRING_EMPTY -> ch.deliverTextMessage("")
                SctpAssociationCodec.PPID_BINARY -> ch.deliverBinaryMessage(msg.userData)
                SctpAssociationCodec.PPID_BINARY_EMPTY -> ch.deliverBinaryMessage(ByteArray(0))
            }
        }
    }

    private fun handleDcepMessage(streamId: Int, bytes: ByteArray) {
        if (SctpAssociationCodec.isDcepAck(bytes)) {
            val ch = lock.withLock { dataChannelsByKey[streamId]?.channel }
            ch?.notifyOpen()
            return
        }
        val openMsg = SctpAssociationCodec.decodeDcepOpen(bytes) ?: return
        val existing = lock.withLock { dataChannelsByKey[streamId]?.channel }
        if (existing != null) {
            existing.notifyOpen()
            sendDataChunk(
                streamId = streamId,
                ppid = SctpAssociationCodec.PPID_DCEP,
                userData = SctpAssociationCodec.encodeDcepAck(),
                unordered = false,
                channel = null
            )
            return
        }

        val remoteChannel = RtcDataChannel(
            label = openMsg.label,
            ordered = openMsg.ordered,
            maxPacketLifeTime = openMsg.maxPacketLifeTime,
            maxRetransmits = openMsg.maxRetransmits,
            protocol = openMsg.protocol,
            negotiated = false,
            id = streamId,
            initialState = RtcDataChannelState.OPEN,
            sendTextImpl = { ch, text -> sendDataChannelPayload(ch, text.encodeToByteArray(), isBinary = false) },
            sendBinaryImpl = { ch, data -> sendDataChannelPayload(ch, data, isBinary = true) },
            closeImpl = { ch -> closeDataChannel(ch) }
        )
        val st = DataChannelState(remoteChannel, dcepOpenSent = true)
        lock.withLock {
            dataChannelsByKey[streamId] = st
        }
        sendDataChunk(
            streamId = streamId,
            ppid = SctpAssociationCodec.PPID_DCEP,
            userData = SctpAssociationCodec.encodeDcepAck(),
            unordered = false,
            channel = null
        )
        remoteChannel.notifyOpen()
        onDataChannel?.invoke(remoteChannel)
    }

    private fun handleSctpSack(chunk: SctpChunk) {
        val cumAck = SctpAssociationCodec.parseSackCumulativeTsnAck(chunk.value) ?: return
        val acked = lock.withLock {
            val removed = ArrayList<UnackedSctpChunk>()
            val iter = unackedChunks.iterator()
            while (iter.hasNext()) {
                val u = iter.next()
                if (u.tsn <= cumAck) {
                    removed.add(u)
                    iter.remove()
                }
            }
            removed
        }
        for (u in acked) {
            u.channel?.consumeBufferedBytes(u.payloadBytes)
        }
    }

    private fun handleSctpForwardTsn(chunk: SctpChunk) {
        if (chunk.value.size < 4) return
        val newCum = ((chunk.value[0].toLong() and 0xFFL) shl 24) or
            ((chunk.value[1].toLong() and 0xFFL) shl 16) or
            ((chunk.value[2].toLong() and 0xFFL) shl 8) or
            (chunk.value[3].toLong() and 0xFFL)
        lock.withLock {
            if (newCum > remoteCumulativeTsn) {
                remoteCumulativeTsn = newCum
            }
        }
    }

    private fun handleSctpReconfig(chunk: SctpChunk) {
        if (chunk.value.size < 2) return
        val streamId = ((chunk.value[0].toInt() and 0xFF) shl 8) or (chunk.value[1].toInt() and 0xFF)
        val ch = lock.withLock { dataChannelsByKey[streamId]?.channel } ?: return
        ch.notifyRemoteClosingAndClosed()
    }

    private fun handleSctpShutdown() {
        val vtag = lock.withLock {
            sctpState = SctpState.CLOSED
            remoteSctpTag
        }
        if (vtag != 0L) {
            sendSctpPacket(verificationTag = vtag, chunks = listOf(SctpAssociationCodec.buildShutdownAckChunk()))
        }
        sctp.updateState("closed")
    }

    private fun sendDataChannelPayload(channel: RtcDataChannel, bytes: ByteArray, isBinary: Boolean) {
        val streamId = channel.id ?: throw WebRtcException(
            message = "RTCDataChannel has no assigned stream id",
            code = "ERR_WEBRTC_INVALID_STATE"
        )
        val ppid = when {
            isBinary && bytes.isEmpty() -> SctpAssociationCodec.PPID_BINARY_EMPTY
            isBinary -> SctpAssociationCodec.PPID_BINARY
            bytes.isEmpty() -> SctpAssociationCodec.PPID_STRING_EMPTY
            else -> SctpAssociationCodec.PPID_STRING
        }
        channel.addBufferedBytes(bytes.size.toLong())
        lock.withLock { messagesSent++ }
        sendDataChunk(
            streamId = streamId,
            ppid = ppid,
            userData = bytes,
            unordered = !channel.ordered,
            channel = channel
        )
    }

    private fun sendDataChunk(
        streamId: Int,
        ppid: Long,
        userData: ByteArray,
        unordered: Boolean,
        channel: RtcDataChannel?
    ) {
        val sendInfo = lock.withLock {
            if (sctpState != SctpState.CONNECTED) return@withLock null
            val tsn = nextOutboundTsn++
            val dcState = dataChannelsByKey[streamId]
            val seq = if (unordered || dcState == null || ppid == SctpAssociationCodec.PPID_DCEP) {
                0
            } else {
                val s = dcState.nextOutboundStreamSeq
                dcState.nextOutboundStreamSeq = (s + 1) and 0xFFFF
                s
            }
            val chunk = SctpAssociationCodec.buildDataChunk(
                tsn = tsn,
                streamId = streamId,
                streamSequence = seq,
                ppid = ppid,
                userData = userData,
                unordered = unordered
            )
            val now = TimeSource.Monotonic.markNow()
            unackedChunks.add(
                UnackedSctpChunk(
                    tsn = tsn,
                    chunk = chunk,
                    channel = channel,
                    payloadBytes = userData.size.toLong(),
                    lastSentMark = now,
                    createdMark = now
                )
            )
            remoteSctpTag to chunk
        } ?: return

        sendSctpPacket(verificationTag = sendInfo.first, chunks = listOf(sendInfo.second))
    }

    private fun closeDataChannel(channel: RtcDataChannel) {
        val streamId = channel.id
        val vtag = lock.withLock {
            if (sctpState == SctpState.CONNECTED && dtlsSession?.isEstablished == true) remoteSctpTag else 0L
        }
        if (streamId != null && vtag != 0L) {
            val payload = byteArrayOf(((streamId ushr 8) and 0xFF).toByte(), (streamId and 0xFF).toByte())
            sendSctpPacket(verificationTag = vtag, chunks = listOf(SctpChunk(CHUNK_RE_CONFIG, 0, payload)))
        }
        channel.markClosed()
    }

    private fun sendSctpPacket(verificationTag: Long, chunks: List<SctpChunk>) {
        val dtls = lock.withLock { dtlsSession } ?: return
        val pkt = SctpAssociationCodec.encodePacket(
            sourcePort = DEFAULT_SCTP_PORT,
            destinationPort = remoteSctpPort,
            verificationTag = verificationTag,
            chunks = chunks
        )
        dtls.sendApplicationData(pkt)
    }

    private fun tickPeriodicProtocolWork() {
        val closed = lock.withLock { curSignalingState == RtcSignalingState.CLOSED }
        if (closed) return

        val needIceCheck = lock.withLock {
            !localCheckSucceeded && boundPort > 0 && remoteHost != null && remotePort > 0 && iceCheckAttemptCount < 80
        }
        if (needIceCheck) {
            sendStunBindingCheck()
        }

        val dtls = lock.withLock { dtlsSession }
        if (dtls != null && lock.withLock { localCheckSucceeded } && !dtls.isEstablished) {
            if (!dtls.startIfReady()) {
                dtls.pollRetransmit()
            }
        }

        val sctpRetransmit = lock.withLock {
            if (dtls == null || !dtls.isEstablished) return@withLock null
            when (sctpState) {
                SctpState.INIT_SENT -> 0L to listOfNotNull(cachedInitChunk)
                SctpState.COOKIE_ECHO_SENT -> remoteSctpTag to listOfNotNull(cachedCookieEchoChunk)
                else -> null
            }
        }
        if (sctpRetransmit != null && sctpRetransmit.second.isNotEmpty()) {
            sendSctpPacket(verificationTag = sctpRetransmit.first, chunks = sctpRetransmit.second)
        }

        // Retransmit unacked DATA chunks or emit FORWARD_TSN when maxRetransmits / maxPacketLifeTime is exceeded
        val (toResend, forwardTsns, vtag) = lock.withLock {
            if (sctpState != SctpState.CONNECTED) {
                return@withLock Triple(emptyList<SctpChunk>(), emptyList<SctpChunk>(), 0L)
            }
            val resend = ArrayList<SctpChunk>()
            val fwd = ArrayList<SctpChunk>()
            val iter = unackedChunks.iterator()
            while (iter.hasNext()) {
                val u = iter.next()
                if (u.lastSentMark.elapsedNow().inWholeMilliseconds < 60L) continue
                val ch = u.channel
                val maxRexmit = ch?.maxRetransmits
                val maxLifeMs = ch?.maxPacketLifeTime
                val expired = (maxRexmit != null && u.retransmits >= maxRexmit) ||
                    (maxLifeMs != null && u.createdMark.elapsedNow().inWholeMilliseconds >= maxLifeMs)
                if (expired) {
                    iter.remove()
                    ch?.consumeBufferedBytes(u.payloadBytes)
                    fwd.add(SctpAssociationCodec.buildForwardTsnChunk(u.tsn))
                } else {
                    u.retransmits++
                    u.lastSentMark = TimeSource.Monotonic.markNow()
                    resend.add(u.chunk)
                }
            }
            Triple(resend, fwd, remoteSctpTag)
        }
        if (vtag != 0L) {
            for (c in toResend) {
                sendSctpPacket(verificationTag = vtag, chunks = listOf(c))
            }
            for (f in forwardTsns) {
                sendSctpPacket(verificationTag = vtag, chunks = listOf(f))
            }
        }
    }

    private fun sendRawDatagram(bytes: ByteArray) {
        val (addr, port) = lock.withLock { remoteHost to remotePort }
        if (addr != null && port > 0) {
            sendPeerDatagram(bytes, addr, port)
        }
    }

    private fun sendPeerDatagram(bytes: ByteArray, address: String, port: Int) {
        val relayedRoute = lock.withLock {
            val alloc = turnAllocation
            val mustRelay = currentConfig.iceTransportPolicy == RtcIceTransportPolicy.RELAY || selectedRemoteIsRelay
            if (alloc != null && mustRelay) {
                alloc.serverIp to alloc.serverPort
            } else {
                null
            }
        }
        if (relayedRoute != null) {
            ensureTurnPermissionIfAllocated(address)
            val ind = StunCodec.buildSendIndication(
                peerAddress = StunXorAddress(address, port, family = 1),
                data = bytes
            )
            sendRawDatagramTo(ind, relayedRoute.first, relayedRoute.second)
        } else {
            val allowDirect = lock.withLock { currentConfig.iceTransportPolicy != RtcIceTransportPolicy.RELAY }
            if (allowDirect) {
                sendRawDatagramTo(bytes, address, port)
            }
        }
    }

    private fun sendRawDatagramTo(bytes: ByteArray, address: String, port: Int) {
        val shouldStart = lock.withLock {
            val sock = socket
            if (curSignalingState == RtcSignalingState.CLOSED || sock == null) {
                false
            } else {
                pendingOutboundDatagrams.addLast(OutboundSendTask(bytes, address, port, sock))
                if (outboundSendActive) {
                    false
                } else {
                    outboundSendActive = true
                    true
                }
            }
        }
        if (shouldStart) {
            drainNextOutboundDatagram()
        }
    }

    private fun drainNextOutboundDatagram() {
        val task = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED || socket == null || pendingOutboundDatagrams.isEmpty()) {
                pendingOutboundDatagrams.clear()
                outboundSendActive = false
                null
            } else {
                val next = pendingOutboundDatagrams.removeFirst()
                bytesSent += next.bytes.size.toLong()
                packetsSent++
                next
            }
        } ?: return

        if (task.socket.isDisposed) {
            drainNextOutboundDatagram()
            return
        }

        eventLoop.withCurrent {
            if (task.socket.isDisposed) {
                drainNextOutboundDatagram()
                return@withCurrent
            }
            task.socket.send(KNodeBuffer.from(task.bytes), port = task.port, address = task.address)
                .then(
                    onFulfilled = { drainNextOutboundDatagram() },
                    onRejected = { drainNextOutboundDatagram() }
                )
        }
    }

    private fun transitionIceAndPeerFailed() {
        val (iceCh, connCh) = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) return@withLock false to false
            val ic = curIceConnectionState != RtcIceConnectionState.FAILED
            val cc = curConnectionState != RtcPeerConnectionState.FAILED
            curIceConnectionState = RtcIceConnectionState.FAILED
            curConnectionState = RtcPeerConnectionState.FAILED
            ic to cc
        }
        if (iceCh) {
            iceTransport.updateState(RtcIceConnectionState.FAILED)
            onIceConnectionStateChange?.invoke(RtcIceConnectionState.FAILED)
        }
        if (connCh) {
            onConnectionStateChange?.invoke(RtcPeerConnectionState.FAILED)
        }
    }

    private data class StatsSnapshot(
        val bytesSent: Long,
        val bytesReceived: Long,
        val packetsSent: Long,
        val packetsReceived: Long,
        val messagesSent: Long,
        val messagesReceived: Long,
        val iceState: String,
        val dtlsState: String,
        val selectedPair: RtcIceCandidatePair?,
        val channels: List<RtcDataChannel>
    )

    private data class CloseInfo(
        val sendShutdown: Boolean,
        val remoteTag: Long,
        val remoteCumTsn: Long,
        val remoteSctpPort: Int,
        val dtlsSession: DtlsTransportSession?,
        val remoteHost: String?,
        val remotePort: Int,
        val relayedRoute: Pair<String, Int>?,
        val allowDirect: Boolean,
        val socket: KNodeDgramSocket?,
        val msgDisposable: KNodeDisposable?,
        val errDisposable: KNodeDisposable?,
        val timer: KNodeTimerHandle?,
        val channels: List<RtcDataChannel>
    )
}
