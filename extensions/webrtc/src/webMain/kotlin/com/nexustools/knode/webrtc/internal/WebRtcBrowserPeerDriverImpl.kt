package com.nexustools.knode.webrtc.internal

import com.nexustools.knode.webrtc.RtcConfiguration
import com.nexustools.knode.webrtc.RtcDataChannel
import com.nexustools.knode.webrtc.RtcDataChannelInit
import com.nexustools.knode.webrtc.RtcDataChannelState
import com.nexustools.knode.webrtc.RtcIceCandidate
import com.nexustools.knode.webrtc.RtcIceConnectionState
import com.nexustools.knode.webrtc.RtcIceGatheringState
import com.nexustools.knode.webrtc.RtcPeerConnectionState
import com.nexustools.knode.webrtc.RtcSdpType
import com.nexustools.knode.webrtc.RtcSessionDescription
import com.nexustools.knode.webrtc.RtcSignalingState
import com.nexustools.knode.webrtc.RtcStatsEntry
import com.nexustools.knode.webrtc.RtcStatsReport
import com.nexustools.knode.webrtc.SdpParser
import com.nexustools.knode.webrtc.WebRtcException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

internal class WebRtcBrowserPeerDriverImpl(
    configuration: RtcConfiguration,
    private val listener: WebRtcBrowserPeerListener
) : WebRtcBrowserPeerDriver {

    private val peerHandle: Any = webBridgeCreatePeerConnection(
        iceServersArr = encodeIceServers(configuration),
        iceTransportPolicy = configuration.iceTransportPolicy.wireValue,
        bundlePolicy = configuration.bundlePolicy.wireValue,
        rtcpMuxPolicy = configuration.rtcpMuxPolicy.wireValue,
        iceCandidatePoolSize = configuration.iceCandidatePoolSize.coerceAtLeast(0),
        onSignalingState = { listener.onSignalingStateChange(parseSignalingState(it)) },
        onIceGatheringState = { listener.onIceGatheringStateChange(parseIceGatheringState(it)) },
        onIceConnectionState = { listener.onIceConnectionStateChange(parseIceConnectionState(it)) },
        onConnectionState = { listener.onConnectionStateChange(parseConnectionState(it)) },
        onIceCandidate = { hasCand, cand, sdpMid, sdpMLineIndex, ufrag ->
            if (!hasCand || cand.isBlank()) {
                listener.onIceCandidate(null)
            } else {
                val mid = sdpMid.ifEmpty { null }
                val mLine = if (sdpMLineIndex >= 0) sdpMLineIndex else null
                val parsed = SdpParser.parseCandidateLine(
                    rawLine = cand,
                    sdpMid = mid,
                    sdpMLineIndex = mLine
                )
                val resolved = parsed?.let {
                    if (it.usernameFragment == null && ufrag.isNotEmpty()) {
                        it.copy(usernameFragment = ufrag)
                    } else {
                        it
                    }
                } ?: RtcIceCandidate(
                    candidate = cand,
                    sdpMid = mid,
                    sdpMLineIndex = mLine,
                    usernameFragment = ufrag.ifEmpty { null }
                )
                listener.onIceCandidate(resolved)
            }
        },
        onDataChannel = { dcHandle, label, ordered, maxLife, maxRetrans, protocol, negotiated, id, readyState ->
            val channel = wrapBrowserDataChannel(
                dcHandle = dcHandle,
                label = label,
                ordered = ordered,
                maxPacketLifeTime = if (maxLife >= 0) maxLife else null,
                maxRetransmits = if (maxRetrans >= 0) maxRetrans else null,
                protocol = protocol,
                negotiated = negotiated,
                id = if (id >= 0) id else null,
                initialState = parseDataChannelState(readyState)
            )
            listener.onDataChannel(channel)
        },
        onNegotiationNeeded = { listener.onNegotiationNeeded() },
        onIceCandidateError = { listener.onIceCandidateError(it) }
    )

    override val signalingState: RtcSignalingState
        get() = parseSignalingState(readStateSegment(0))

    override val iceGatheringState: RtcIceGatheringState
        get() = parseIceGatheringState(readStateSegment(1))

    override val iceConnectionState: RtcIceConnectionState
        get() = parseIceConnectionState(readStateSegment(2))

    override val connectionState: RtcPeerConnectionState
        get() = parseConnectionState(readStateSegment(3))

    override val localDescription: RtcSessionDescription?
        get() = readDescriptionSlot("localDescription")

    override val remoteDescription: RtcSessionDescription?
        get() = readDescriptionSlot("remoteDescription")

    override val currentLocalDescription: RtcSessionDescription?
        get() = readDescriptionSlot("currentLocalDescription")

    override val currentRemoteDescription: RtcSessionDescription?
        get() = readDescriptionSlot("currentRemoteDescription")

    override val pendingLocalDescription: RtcSessionDescription?
        get() = readDescriptionSlot("pendingLocalDescription")

    override val pendingRemoteDescription: RtcSessionDescription?
        get() = readDescriptionSlot("pendingRemoteDescription")

    override suspend fun createOffer(iceRestart: Boolean): RtcSessionDescription =
        awaitDescriptionOp { onOk, onErr ->
            webBridgeCreateOffer(peerHandle, iceRestart, onOk, onErr)
        }

    override suspend fun createAnswer(): RtcSessionDescription =
        awaitDescriptionOp { onOk, onErr ->
            webBridgeCreateAnswer(peerHandle, onOk, onErr)
        }

    override suspend fun setLocalDescription(description: RtcSessionDescription?) =
        awaitUnitOp { onOk, onErr ->
            webBridgeSetLocalDescription(
                peerHandle = peerHandle,
                hasDescription = description != null,
                type = description?.type?.wireValue ?: "",
                sdp = description?.sdp ?: "",
                onSuccess = onOk,
                onError = onErr
            )
        }

    override suspend fun setRemoteDescription(description: RtcSessionDescription) =
        awaitUnitOp { onOk, onErr ->
            webBridgeSetRemoteDescription(
                peerHandle = peerHandle,
                type = description.type.wireValue,
                sdp = description.sdp,
                onSuccess = onOk,
                onError = onErr
            )
        }

    override suspend fun addIceCandidate(candidate: RtcIceCandidate?) =
        awaitUnitOp { onOk, onErr ->
            webBridgeAddIceCandidate(
                peerHandle = peerHandle,
                hasCandidate = candidate != null,
                candidate = candidate?.candidate ?: "",
                hasSdpMid = candidate?.sdpMid != null,
                sdpMid = candidate?.sdpMid ?: "",
                hasSdpMLineIndex = candidate?.sdpMLineIndex != null,
                sdpMLineIndex = candidate?.sdpMLineIndex ?: -1,
                hasUsernameFragment = candidate?.usernameFragment != null,
                usernameFragment = candidate?.usernameFragment ?: "",
                onSuccess = onOk,
                onError = onErr
            )
        }

    override fun createDataChannel(label: String, options: RtcDataChannelInit): RtcDataChannel {
        val dcHandle = webBridgeCreateDataChannel(
            peerHandle = peerHandle,
            label = label,
            ordered = options.ordered,
            maxPacketLifeTime = options.maxPacketLifeTime ?: -1,
            maxRetransmits = options.maxRetransmits ?: -1,
            protocol = options.protocol,
            negotiated = options.negotiated,
            id = options.id ?: -1
        )
        val assigned = webBridgeGetDataChannelId(dcHandle)
        return wrapBrowserDataChannel(
            dcHandle = dcHandle,
            label = label,
            ordered = options.ordered,
            maxPacketLifeTime = options.maxPacketLifeTime,
            maxRetransmits = options.maxRetransmits,
            protocol = options.protocol,
            negotiated = options.negotiated,
            id = if (assigned >= 0) assigned else options.id,
            initialState = RtcDataChannelState.CONNECTING
        )
    }

    override fun setConfiguration(configuration: RtcConfiguration) {
        webBridgeSetConfiguration(
            peerHandle = peerHandle,
            iceServersArr = encodeIceServers(configuration),
            iceTransportPolicy = configuration.iceTransportPolicy.wireValue,
            bundlePolicy = configuration.bundlePolicy.wireValue,
            rtcpMuxPolicy = configuration.rtcpMuxPolicy.wireValue,
            iceCandidatePoolSize = configuration.iceCandidatePoolSize.coerceAtLeast(0)
        )
    }

    override fun restartIce() {
        webBridgeRestartIce(peerHandle)
    }

    override suspend fun getStats(): RtcStatsReport = suspendCancellableCoroutine { cont ->
        val entries = LinkedHashMap<String, RtcStatsEntry>()
        webBridgeGetStats(
            peerHandle = peerHandle,
            onEntry = { id, timestampMs, type, pairsSerialized ->
                val values = LinkedHashMap<String, Any>()
                if (pairsSerialized.isNotEmpty()) {
                    for (line in pairsSerialized.split('\n')) {
                        val eq = line.indexOf('=')
                        if (eq > 0) {
                            val k = line.substring(0, eq)
                            val v = line.substring(eq + 1)
                            val parsed: Any = v.toLongOrNull() ?: v.toDoubleOrNull() ?: when (v) {
                                "true" -> true
                                "false" -> false
                                else -> v
                            }
                            values[k] = parsed
                        }
                    }
                }
                entries[id] = RtcStatsEntry(
                    id = id,
                    timestampMs = timestampMs,
                    type = type,
                    values = values
                )
            },
            onDone = {
                if (cont.isActive) {
                    cont.resume(RtcStatsReport(entries))
                }
            },
            onError = { err ->
                if (cont.isActive) {
                    cont.resumeWithException(WebRtcException(err, code = "ERR_WEBRTC_BROWSER"))
                }
            }
        )
    }

    override fun close() {
        webBridgeClosePeer(peerHandle)
    }

    private fun wrapBrowserDataChannel(
        dcHandle: Any,
        label: String,
        ordered: Boolean,
        maxPacketLifeTime: Int?,
        maxRetransmits: Int?,
        protocol: String,
        negotiated: Boolean,
        id: Int?,
        initialState: RtcDataChannelState
    ): RtcDataChannel {
        val channel = RtcDataChannel(
            label = label,
            ordered = ordered,
            maxPacketLifeTime = maxPacketLifeTime,
            maxRetransmits = maxRetransmits,
            protocol = protocol,
            negotiated = negotiated,
            id = id,
            initialState = initialState,
            sendTextImpl = { _, text -> webBridgeDataChannelSendText(dcHandle, text) },
            sendBinaryImpl = { _, bytes -> webBridgeDataChannelSendBinary(dcHandle, bytes) },
            closeImpl = { _ -> webBridgeDataChannelClose(dcHandle) }
        )
        webBridgeAttachDataChannel(
            dcHandle = dcHandle,
            onOpen = { resolvedId ->
                if (resolvedId >= 0) channel.assignIdIfAbsent(resolvedId)
                channel.notifyOpen()
            },
            onClosing = { channel.onClosing?.invoke() },
            onClose = { channel.notifyRemoteClosingAndClosed() },
            onError = { err -> channel.deliverError(err) },
            onText = { text -> channel.deliverTextMessage(text) },
            onBinary = { bytes -> channel.deliverBinaryMessage(bytes) }
        )
        return channel
    }

    private fun encodeIceServers(configuration: RtcConfiguration): Any {
        val arr = webBridgeNewArray()
        for (server in configuration.iceServers) {
            if (server.urls.isEmpty()) continue
            val urlsArr = webBridgeNewArray()
            for (url in server.urls) {
                webBridgePushString(urlsArr, url)
            }
            webBridgePushIceServer(
                arr = arr,
                urlsArr = urlsArr,
                hasUsername = server.username != null,
                username = server.username ?: "",
                hasCredential = server.credential != null,
                credential = server.credential ?: "",
                credentialType = server.credentialType
            )
        }
        return arr
    }

    private fun readStateSegment(index: Int): String {
        val raw = webBridgeGetPeerStates(peerHandle)
        val parts = raw.split('|')
        return parts.getOrNull(index).orEmpty()
    }

    private fun readDescriptionSlot(slot: String): RtcSessionDescription? {
        var result: RtcSessionDescription? = null
        val present = webBridgeGetDescription(peerHandle, slot) { type, sdp ->
            result = RtcSessionDescription(
                type = RtcSdpType.fromWireValue(type),
                sdp = sdp
            )
        }
        return if (present) result else null
    }

    private suspend fun awaitDescriptionOp(
        block: ((String, String) -> Unit, (String) -> Unit) -> Unit
    ): RtcSessionDescription = suspendCancellableCoroutine { cont ->
        block(
            { type, sdp ->
                if (cont.isActive) {
                    cont.resume(RtcSessionDescription(RtcSdpType.fromWireValue(type), sdp))
                }
            },
            { err ->
                if (cont.isActive) {
                    cont.resumeWithException(WebRtcException(err, code = "ERR_WEBRTC_BROWSER"))
                }
            }
        )
    }

    private suspend fun awaitUnitOp(
        block: (() -> Unit, (String) -> Unit) -> Unit
    ) = suspendCancellableCoroutine { cont ->
        block(
            {
                if (cont.isActive) {
                    cont.resume(Unit)
                }
            },
            { err ->
                if (cont.isActive) {
                    cont.resumeWithException(WebRtcException(err, code = "ERR_WEBRTC_BROWSER"))
                }
            }
        )
    }

    private fun parseSignalingState(raw: String): RtcSignalingState =
        RtcSignalingState.entries.firstOrNull { it.wireValue == raw.trim().lowercase() }
            ?: RtcSignalingState.STABLE

    private fun parseIceGatheringState(raw: String): RtcIceGatheringState =
        RtcIceGatheringState.entries.firstOrNull { it.wireValue == raw.trim().lowercase() }
            ?: RtcIceGatheringState.NEW

    private fun parseIceConnectionState(raw: String): RtcIceConnectionState =
        RtcIceConnectionState.entries.firstOrNull { it.wireValue == raw.trim().lowercase() }
            ?: RtcIceConnectionState.NEW

    private fun parseConnectionState(raw: String): RtcPeerConnectionState =
        RtcPeerConnectionState.entries.firstOrNull { it.wireValue == raw.trim().lowercase() }
            ?: RtcPeerConnectionState.NEW

    private fun parseDataChannelState(raw: String): RtcDataChannelState =
        RtcDataChannelState.entries.firstOrNull { it.wireValue == raw.trim().lowercase() }
            ?: RtcDataChannelState.CONNECTING
}
