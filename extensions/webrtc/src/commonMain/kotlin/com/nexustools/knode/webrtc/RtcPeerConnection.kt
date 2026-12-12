package com.nexustools.knode.webrtc

import com.nexustools.knode.webrtc.internal.DtlsCertificateGenerator
import com.nexustools.knode.webrtc.internal.DtlsTransportSession
import com.nexustools.knode.webrtc.internal.ensureWebRtcKNodeModulesRegistered
import com.nexustools.knode.webrtc.internal.webRtcCurrentEpochMs
import com.nexustools.knode.api.KNodeDgramSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.dgram.KNodeDgram
import com.nexustools.knode.runtime.KNodePlatformLock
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

        private fun generatePeerId(): String {
            ensureWebRtcKNodeModulesRegistered()
            return KNodeCrypto.randomUUID()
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
    }

    private val lock = KNodePlatformLock()
    private val eventLoop: KNodeEventLoop = KNodeEventLoop.current()
    private var currentConfig: RtcConfiguration = configuration

    private val localUfrag: String = randomAlnum(8)
    private val localPwd: String = randomAlnum(24)
    private val iceTieBreaker: ULong = randomULong()
    private val localSdpSessionId: String = ((randomUInt32() and 0x7FFF_FFFFL) + 10000L).toString()
    private var localSdpSessionVersion: Long = 2L

    private var cachedCertificate: RtcCertificate? = configuration.certificates.firstOrNull()

    val iceTransport: RtcIceTransport = RtcIceTransport().apply {
        setLocalParameters(localUfrag, localPwd)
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

    private var remoteHost: String? = null
    private var remotePort: Int = 0
    private var pendingStunTxId: ByteArray? = null
    private var localCheckSucceeded: Boolean = false
    private var remoteCheckReceived: Boolean = false
    private var iceCheckAttemptCount: Int = 0

    private var dtlsSession: DtlsTransportSession? = null
    private var dtlsClientRole: Boolean = false

    // SCTP state
    private enum class SctpState { IDLE, INIT_SENT, COOKIE_ECHO_SENT, CONNECTED, CLOSED }
    private var sctpState: SctpState = SctpState.IDLE
    private var localSctpTag: Long = (randomUInt32() and 0x7FFF_FFFFL).coerceAtLeast(1L)
    private var remoteSctpTag: Long = 0L
    private var nextOutboundTsn: Long = (randomUInt32() and 0x0FFF_FFFFL) + 1L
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
        get() = lock.withLock { pendLocalDesc ?: curLocalDesc }

    val currentLocalDescription: RtcSessionDescription?
        get() = lock.withLock { curLocalDesc }

    val pendingLocalDescription: RtcSessionDescription?
        get() = lock.withLock { pendLocalDesc }

    val remoteDescription: RtcSessionDescription?
        get() = lock.withLock { pendRemoteDesc ?: curRemoteDesc }

    val currentRemoteDescription: RtcSessionDescription?
        get() = lock.withLock { curRemoteDesc }

    val pendingRemoteDescription: RtcSessionDescription?
        get() = lock.withLock { pendRemoteDesc }

    val signalingState: RtcSignalingState
        get() = lock.withLock { curSignalingState }

    val iceGatheringState: RtcIceGatheringState
        get() = lock.withLock { curIceGatheringState }

    val iceConnectionState: RtcIceConnectionState
        get() = lock.withLock { curIceConnectionState }

    val connectionState: RtcPeerConnectionState
        get() = lock.withLock { curConnectionState }

    val canTrickleIceCandidates: Boolean?
        get() = lock.withLock { if (curRemoteDesc != null || pendRemoteDesc != null) true else null }

    fun getConfiguration(): RtcConfiguration = lock.withLock { currentConfig }

    fun setConfiguration(config: RtcConfiguration) {
        lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                throw IllegalStateException("RTCPeerConnection is closed")
            }
            currentConfig = config
        }
    }

    fun getSenders(): List<RtcRtpSender> = lock.withLock { transceivers.map { it.sender } }

    fun getReceivers(): List<RtcRtpReceiver> = lock.withLock { transceivers.map { it.receiver } }

    fun getTransceivers(): List<RtcRtpTransceiver> = lock.withLock { transceivers.toList() }

    fun addTrack(track: RtcMediaTrack, streamIds: List<String> = emptyList()): RtcRtpSender {
        val sender = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                throw IllegalStateException("RTCPeerConnection is closed")
            }
            val reusable = transceivers.firstOrNull {
                !it.stopped && it.kind == track.kind && it.sender.track == null
            }
            if (reusable != null) {
                reusable.sender.track = track
                reusable.sender
            } else {
                val mid = (nextMidIndex++).toString()
                val snd = RtcRtpSender(KNodeCrypto.randomUUID(), track, streamIds, iceTransport)
                val rcv = RtcRtpReceiver(
                    KNodeCrypto.randomUUID(),
                    RtcMediaTrack(KNodeCrypto.randomUUID(), track.kind, "remote-${track.kind}"),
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
                throw IllegalStateException("RTCPeerConnection is closed")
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
        val normKind = kind.trim().lowercase()
        require(normKind == "audio" || normKind == "video") {
            "Unsupported media kind '$kind'"
        }
        val tr = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                throw IllegalStateException("RTCPeerConnection is closed")
            }
            val mid = (nextMidIndex++).toString()
            val snd = RtcRtpSender(KNodeCrypto.randomUUID(), track, streamIds, iceTransport)
            val rcv = RtcRtpReceiver(
                KNodeCrypto.randomUUID(),
                RtcMediaTrack(KNodeCrypto.randomUUID(), normKind, "remote-$normKind"),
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
        val (dcState, needsNegotiation, isSctpReady) = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                throw IllegalStateException("RTCPeerConnection is closed")
            }
            val explicitId = options.id
            if (explicitId != null) {
                require(explicitId in 0..65534) { "Invalid RTCDataChannel id $explicitId" }
                if (explicitId in dataChannelsByKey) {
                    throw IllegalStateException("DataChannel id $explicitId is already in use")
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
        val cert = ensureCertificate()
        val sdp = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                throw IllegalStateException("RTCPeerConnection is closed")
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

    fun createAnswer(): RtcSessionDescription {
        val cert = ensureCertificate()
        val sdp = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                throw IllegalStateException("RTCPeerConnection is closed")
            }
            if (curSignalingState != RtcSignalingState.HAVE_REMOTE_OFFER &&
                curSignalingState != RtcSignalingState.HAVE_LOCAL_PRANSWER
            ) {
                throw IllegalStateException(
                    "Cannot createAnswer in signalingState '${curSignalingState.wireValue}'"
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

    fun setLocalDescription(description: RtcSessionDescription? = null) {
        val target = description ?: when (lock.withLock { curSignalingState }) {
            RtcSignalingState.HAVE_REMOTE_OFFER,
            RtcSignalingState.HAVE_LOCAL_PRANSWER -> createAnswer()
            else -> createOffer()
        }

        val (prevSigState, nextSigState, parsedSetup) = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                throw IllegalStateException("RTCPeerConnection is closed")
            }
            val parsed = SdpParser.parse(target.sdp)
            val mSetup = parsed.mediaSections.firstOrNull()?.setup
            val oldState = curSignalingState
            val newState = when (target.type) {
                RtcSdpType.OFFER -> {
                    if (oldState != RtcSignalingState.STABLE && oldState != RtcSignalingState.HAVE_LOCAL_OFFER) {
                        throw IllegalStateException("Cannot apply local offer in state '${oldState.wireValue}'")
                    }
                    pendLocalDesc = target
                    RtcSignalingState.HAVE_LOCAL_OFFER
                }
                RtcSdpType.PRANSWER -> {
                    if (oldState != RtcSignalingState.HAVE_REMOTE_OFFER && oldState != RtcSignalingState.HAVE_LOCAL_PRANSWER) {
                        throw IllegalStateException("Cannot apply local pranswer in state '${oldState.wireValue}'")
                    }
                    pendLocalDesc = target
                    RtcSignalingState.HAVE_LOCAL_PRANSWER
                }
                RtcSdpType.ANSWER -> {
                    if (oldState != RtcSignalingState.HAVE_REMOTE_OFFER && oldState != RtcSignalingState.HAVE_LOCAL_PRANSWER) {
                        throw IllegalStateException("Cannot apply local answer in state '${oldState.wireValue}'")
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

    fun setRemoteDescription(description: RtcSessionDescription) {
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
                throw IllegalStateException("RTCPeerConnection is closed")
            }
            val oldState = curSignalingState
            val newState = when (description.type) {
                RtcSdpType.OFFER -> {
                    if (oldState != RtcSignalingState.STABLE && oldState != RtcSignalingState.HAVE_REMOTE_OFFER) {
                        throw IllegalStateException("Cannot apply remote offer in state '${oldState.wireValue}'")
                    }
                    pendRemoteDesc = description
                    RtcSignalingState.HAVE_REMOTE_OFFER
                }
                RtcSdpType.PRANSWER -> {
                    if (oldState != RtcSignalingState.HAVE_LOCAL_OFFER && oldState != RtcSignalingState.HAVE_REMOTE_PRANSWER) {
                        throw IllegalStateException("Cannot apply remote pranswer in state '${oldState.wireValue}'")
                    }
                    pendRemoteDesc = description
                    RtcSignalingState.HAVE_REMOTE_PRANSWER
                }
                RtcSdpType.ANSWER -> {
                    if (oldState != RtcSignalingState.HAVE_LOCAL_OFFER && oldState != RtcSignalingState.HAVE_REMOTE_PRANSWER) {
                        throw IllegalStateException("Cannot apply remote answer in state '${oldState.wireValue}'")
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
                            sender = RtcRtpSender(KNodeCrypto.randomUUID(), null, emptyList(), iceTransport),
                            receiver = RtcRtpReceiver(
                                KNodeCrypto.randomUUID(),
                                RtcMediaTrack(KNodeCrypto.randomUUID(), sec.kind, "remote-${sec.kind}"),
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

    fun addIceCandidate(candidate: RtcIceCandidate?) {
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
            ) ?: throw IllegalArgumentException("Invalid ICE candidate '${candidate.candidate}'")
        }
        val shouldStart = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) return@withLock false
            iceTransport.addRemoteCandidate(normalized)
            if (remoteHost == null && normalized.address != null && normalized.port != null) {
                remoteHost = normalized.address
                remotePort = normalized.port
                true
            } else {
                false
            }
        }
        if (shouldStart) {
            maybeStartIceChecks()
        }
    }

    fun restartIce() {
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

    fun close() {
        val closeInfo = lock.withLock {
            if (curSignalingState == RtcSignalingState.CLOSED) {
                return@withLock null
            }
            val sendShutdown = sctpState == SctpState.CONNECTED && dtlsSession?.isEstablished == true
            val rTag = remoteSctpTag
            val rCum = remoteCumulativeTsn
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
            val channels = (dataChannelsByKey.values.map { it.channel } + unindexedDataChannels.map { it.channel }).toList()
            unackedChunks.clear()
            pendingInboundDatagrams.clear()
            inboundDrainActive = false
            pendingOutboundDatagrams.clear()
            outboundSendActive = false
            CloseInfo(sendShutdown, rTag, rCum, sock, msgDisp, errDisp, timer, channels)
        } ?: return

        if (closeInfo.sendShutdown) {
            try {
                val pkt = SctpAssociationCodec.encodePacket(
                    sourcePort = DEFAULT_SCTP_PORT,
                    destinationPort = remoteSctpPort,
                    verificationTag = closeInfo.remoteTag,
                    chunks = listOf(SctpAssociationCodec.buildShutdownChunk(closeInfo.remoteCumTsn))
                )
                dtlsSession?.sendApplicationData(pkt)
            } catch (_: Throwable) {
            }
        }

        closeInfo.timer?.cancel()
        closeInfo.msgDisposable?.dispose()
        closeInfo.errDisposable?.dispose()
        closeInfo.socket?.close()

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
                val resolvedAddr = if (bound.address == "0.0.0.0" || bound.address.isBlank()) {
                    currentConfig.localBindAddress
                } else {
                    bound.address
                }
                val firstMid = lock.withLock {
                    val desc = pendLocalDesc ?: curLocalDesc
                    if (desc != null) {
                        SdpParser.parse(desc.sdp).mediaSections.firstOrNull()?.mid ?: "0"
                    } else {
                        "0"
                    }
                }
                val hostCandStr = SdpParser.formatHostCandidateString(
                    foundation = "1",
                    component = 1,
                    protocol = "udp",
                    priority = 2_122_260_223L,
                    address = resolvedAddr,
                    port = bound.port
                )
                val hostCandidate = RtcIceCandidate(
                    candidate = hostCandStr,
                    sdpMid = firstMid,
                    sdpMLineIndex = 0,
                    usernameFragment = localUfrag,
                    foundation = "1",
                    component = 1,
                    protocol = "udp",
                    priority = 2_122_260_223L,
                    address = resolvedAddr,
                    port = bound.port,
                    type = "host"
                )
                val closedNow = lock.withLock {
                    bindInProgress = false
                    if (curSignalingState == RtcSignalingState.CLOSED) {
                        true
                    } else {
                        boundHost = resolvedAddr
                        boundPort = bound.port
                        localCandidatesGathered = true
                        curIceGatheringState = RtcIceGatheringState.COMPLETE
                        iceTransport.addLocalCandidate(hostCandidate)
                        appendCandidateToLocalDescriptionLocked(hostCandidate)
                        false
                    }
                }
                if (!closedNow) {
                    iceTransport.updateGatheringState(RtcIceGatheringState.COMPLETE)
                    onIceCandidate?.invoke(hostCandidate)
                    onIceCandidate?.invoke(null)
                    onIceGatheringStateChange?.invoke(RtcIceGatheringState.COMPLETE)
                    maybeStartIceChecks()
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
                remotePwd.isEmpty()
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

        sendRawDatagramTo(reqInfo.first, reqInfo.second, reqInfo.third)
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

            if (StunCodec.isStunPacket(next.bytes)) {
                handleStunPacket(next.bytes, next.srcAddr, next.srcPort)
            } else if (DtlsTransportSession.isDtlsPacket(next.bytes)) {
                configureDtlsRoleIfReady()
                ensureDtlsSession().receiveDatagram(next.bytes)
            }
        }
    }

    private fun handleStunPacket(bytes: ByteArray, srcAddr: String, srcPort: Int) {
        val peek = StunCodec.parse(bytes, integrityKey = null) ?: return
        if (peek.isRequest) {
            val localKey = localPwd.encodeToByteArray()
            val verified = StunCodec.parse(bytes, integrityKey = localKey) ?: return
            if (verified.messageIntegrityValid == false || verified.fingerprintValid == false) return
            val response = StunCodec.buildBindingResponse(
                transactionId = verified.transactionId,
                xorMappedAddress = StunXorAddress(srcAddr, srcPort, family = 1),
                integrityKey = localKey,
                includeFingerprint = true
            )
            sendRawDatagramTo(response, srcAddr, srcPort)

            val shouldTriggerCheck = lock.withLock {
                if (remoteHost == null) {
                    remoteHost = srcAddr
                    remotePort = srcPort
                }
                remoteCheckReceived = true
                !localCheckSucceeded
            }
            if (shouldTriggerCheck) {
                maybeStartIceChecks()
            }
        } else if (peek.isSuccessResponse) {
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
                val localCand = iceTransport.getLocalCandidates().firstOrNull()
                val remoteCand = iceTransport.getRemoteCandidates().firstOrNull()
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
        val streamId = channel.id ?: throw IllegalStateException("RTCDataChannel has no assigned stream id")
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
            sendRawDatagramTo(bytes, addr, port)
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

        eventLoop.withCurrent {
            task.socket.send(KNodeBuffer.from(task.bytes), port = task.port, address = task.address)
                .then { drainNextOutboundDatagram() }
                .catchError { drainNextOutboundDatagram() }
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
        val socket: KNodeDgramSocket?,
        val msgDisposable: KNodeDisposable?,
        val errDisposable: KNodeDisposable?,
        val timer: KNodeTimerHandle?,
        val channels: List<RtcDataChannel>
    )
}
