package com.nexustools.knode.webrtc.internal

internal expect fun webBridgeHasRtcPeerConnection(): Boolean

internal expect fun webBridgeHasGenerateCertificate(): Boolean

internal expect fun webBridgeRandomUuid(): String

internal expect fun webBridgeGenerateCertificate(
    algorithm: String,
    namedCurve: String,
    onSuccess: (String, String, Double) -> Unit,
    onError: (String) -> Unit
)

internal expect fun webBridgeNewArray(): Any

internal expect fun webBridgePushString(arr: Any, value: String)

internal expect fun webBridgePushIceServer(
    arr: Any,
    urlsArr: Any,
    hasUsername: Boolean,
    username: String,
    hasCredential: Boolean,
    credential: String,
    credentialType: String
)

internal expect fun webBridgeCreatePeerConnection(
    iceServersArr: Any,
    iceTransportPolicy: String,
    bundlePolicy: String,
    rtcpMuxPolicy: String,
    iceCandidatePoolSize: Int,
    onSignalingState: (String) -> Unit,
    onIceGatheringState: (String) -> Unit,
    onIceConnectionState: (String) -> Unit,
    onConnectionState: (String) -> Unit,
    onIceCandidate: (Boolean, String, String, Int, String) -> Unit,
    onDataChannel: (Any, String, Boolean, Int, Int, String, Boolean, Int, String) -> Unit,
    onNegotiationNeeded: () -> Unit,
    onIceCandidateError: (String) -> Unit
): Any

internal expect fun webBridgeAttachDataChannel(
    dcHandle: Any,
    onOpen: (Int) -> Unit,
    onClosing: () -> Unit,
    onClose: () -> Unit,
    onError: (String) -> Unit,
    onText: (String) -> Unit,
    onBinary: (ByteArray) -> Unit
)

internal expect fun webBridgeCreateOffer(
    peerHandle: Any,
    iceRestart: Boolean,
    onSuccess: (String, String) -> Unit,
    onError: (String) -> Unit
)

internal expect fun webBridgeCreateAnswer(
    peerHandle: Any,
    onSuccess: (String, String) -> Unit,
    onError: (String) -> Unit
)

internal expect fun webBridgeSetLocalDescription(
    peerHandle: Any,
    hasDescription: Boolean,
    type: String,
    sdp: String,
    onSuccess: () -> Unit,
    onError: (String) -> Unit
)

internal expect fun webBridgeSetRemoteDescription(
    peerHandle: Any,
    type: String,
    sdp: String,
    onSuccess: () -> Unit,
    onError: (String) -> Unit
)

internal expect fun webBridgeAddIceCandidate(
    peerHandle: Any,
    hasCandidate: Boolean,
    candidate: String,
    hasSdpMid: Boolean,
    sdpMid: String,
    hasSdpMLineIndex: Boolean,
    sdpMLineIndex: Int,
    hasUsernameFragment: Boolean,
    usernameFragment: String,
    onSuccess: () -> Unit,
    onError: (String) -> Unit
)

internal expect fun webBridgeCreateDataChannel(
    peerHandle: Any,
    label: String,
    ordered: Boolean,
    maxPacketLifeTime: Int,
    maxRetransmits: Int,
    protocol: String,
    negotiated: Boolean,
    id: Int
): Any

internal expect fun webBridgeGetDataChannelId(dcHandle: Any): Int

internal expect fun webBridgeDataChannelSendText(dcHandle: Any, text: String)

internal expect fun webBridgeDataChannelSendBinary(dcHandle: Any, bytes: ByteArray)

internal expect fun webBridgeDataChannelClose(dcHandle: Any)

internal expect fun webBridgeSetConfiguration(
    peerHandle: Any,
    iceServersArr: Any,
    iceTransportPolicy: String,
    bundlePolicy: String,
    rtcpMuxPolicy: String,
    iceCandidatePoolSize: Int
)

internal expect fun webBridgeRestartIce(peerHandle: Any)

internal expect fun webBridgeClosePeer(peerHandle: Any)

internal expect fun webBridgeGetPeerStates(peerHandle: Any): String

internal expect fun webBridgeGetDescription(
    peerHandle: Any,
    slot: String,
    outCallback: (String, String) -> Unit
): Boolean

internal expect fun webBridgeGetStats(
    peerHandle: Any,
    onEntry: (String, Double, String, String) -> Unit,
    onDone: () -> Unit,
    onError: (String) -> Unit
)
