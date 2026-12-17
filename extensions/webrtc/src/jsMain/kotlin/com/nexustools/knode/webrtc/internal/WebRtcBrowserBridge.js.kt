package com.nexustools.knode.webrtc.internal

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException

private class JsWebRtcBox(val ref: dynamic)

internal actual fun webBridgeHasRtcPeerConnection(): Boolean =
    js("typeof globalThis !== 'undefined' && typeof globalThis.RTCPeerConnection === 'function'") as Boolean

internal actual fun webBridgeHasGenerateCertificate(): Boolean =
    js(
        "typeof globalThis !== 'undefined' && typeof globalThis.RTCPeerConnection === 'function' && " +
            "typeof globalThis.RTCPeerConnection.generateCertificate === 'function'"
    ) as Boolean

internal actual fun webBridgeRandomUuid(): String {
    val hasRandomUuid = js(
        "typeof globalThis !== 'undefined' && globalThis.crypto != null && typeof globalThis.crypto.randomUUID === 'function'"
    ) as Boolean
    if (hasRandomUuid) {
        return js("globalThis.crypto.randomUUID()") as String
    }
    val hasGetRandomValues = js(
        "typeof globalThis !== 'undefined' && globalThis.crypto != null && typeof globalThis.crypto.getRandomValues === 'function'"
    ) as Boolean
    if (!hasGetRandomValues) {
        throw KNodeUnsupportedCapabilityException(
            capability = "crypto.randomUUID",
            message = "crypto.randomUUID and crypto.getRandomValues are unavailable in this runtime"
        )
    }
    return js(
        "(() => { const b = new Uint8Array(16); globalThis.crypto.getRandomValues(b); " +
            "b[6] = (b[6] & 0x0f) | 0x40; b[8] = (b[8] & 0x3f) | 0x80; " +
            "const h = Array.from(b, x => x.toString(16).padStart(2, '0')).join(''); " +
            "return h.slice(0,8)+'-'+h.slice(8,12)+'-'+h.slice(12,16)+'-'+h.slice(16,20)+'-'+h.slice(20); })()"
    ) as String
}

internal actual fun webBridgeGenerateCertificate(
    algorithm: String,
    namedCurve: String,
    onSuccess: (String, String, Double) -> Unit,
    onError: (String) -> Unit
) {
    val normAlg = algorithm.trim().uppercase()
    val keygen: dynamic = if (normAlg.startsWith("RSA")) {
        js("({ name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256', modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]) })")
    } else {
        val obj: dynamic = js("({ name: 'ECDSA' })")
        obj.namedCurve = namedCurve
        obj
    }
    val promise: dynamic = js("globalThis.RTCPeerConnection").generateCertificate(keygen)
    promise.then(
        { cert: dynamic ->
            val fps: dynamic = cert.getFingerprints()
            val fpObj: dynamic = if (fps != null && (fps.length as Int) > 0) fps[0] else null
            val fpAlg = if (fpObj != null && fpObj.algorithm != null) (fpObj.algorithm as String) else "sha-256"
            val fpVal = if (fpObj != null && fpObj.value != null) (fpObj.value as String).uppercase() else ""
            val exp = if (cert.expires != null) (cert.expires as Double) else 0.0
            onSuccess(fpAlg, fpVal, exp)
        },
        { err: dynamic ->
            val msg = js("(err && err.message) ? String(err.message) : String(err)") as String
            onError(msg)
        }
    )
}

internal actual fun webBridgeNewArray(): Any = JsWebRtcBox(js("[]"))

internal actual fun webBridgePushString(arr: Any, value: String) {
    (arr as JsWebRtcBox).ref.push(value)
}

internal actual fun webBridgePushIceServer(
    arr: Any,
    urlsArr: Any,
    hasUsername: Boolean,
    username: String,
    hasCredential: Boolean,
    credential: String,
    credentialType: String
) {
    val entry: dynamic = js("({})")
    entry.urls = (urlsArr as JsWebRtcBox).ref
    if (hasUsername) entry.username = username
    if (hasCredential) entry.credential = credential
    if (credentialType.isNotEmpty()) entry.credentialType = credentialType
    (arr as JsWebRtcBox).ref.push(entry)
}

private fun buildJsRtcConfig(
    iceServersArr: Any,
    iceTransportPolicy: String,
    bundlePolicy: String,
    rtcpMuxPolicy: String,
    iceCandidatePoolSize: Int
): dynamic {
    val cfg: dynamic = js("({})")
    cfg.iceServers = (iceServersArr as JsWebRtcBox).ref
    cfg.iceTransportPolicy = iceTransportPolicy
    cfg.bundlePolicy = bundlePolicy
    cfg.rtcpMuxPolicy = rtcpMuxPolicy
    cfg.iceCandidatePoolSize = iceCandidatePoolSize
    return cfg
}

internal actual fun webBridgeCreatePeerConnection(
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
): Any {
    val cfg = buildJsRtcConfig(
        iceServersArr = iceServersArr,
        iceTransportPolicy = iceTransportPolicy,
        bundlePolicy = bundlePolicy,
        rtcpMuxPolicy = rtcpMuxPolicy,
        iceCandidatePoolSize = iceCandidatePoolSize
    )
    val Ctor: dynamic = js("globalThis.RTCPeerConnection")
    val pc: dynamic = js("new Ctor(cfg)")
    pc.onsignalingstatechange = { _: dynamic -> onSignalingState(pc.signalingState as String) }
    pc.onicegatheringstatechange = { _: dynamic -> onIceGatheringState(pc.iceGatheringState as String) }
    pc.oniceconnectionstatechange = { _: dynamic -> onIceConnectionState(pc.iceConnectionState as String) }
    pc.onconnectionstatechange = { _: dynamic ->
        val cs = if (pc.connectionState != null) (pc.connectionState as String) else (pc.iceConnectionState as String)
        onConnectionState(cs)
    }
    pc.onicecandidate = { ev: dynamic ->
        val c: dynamic = if (ev != null) ev.candidate else null
        if (c == null) {
            onIceCandidate(false, "", "", -1, "")
        } else {
            onIceCandidate(
                true,
                if (c.candidate != null) (c.candidate as String) else "",
                if (c.sdpMid != null) (c.sdpMid as String) else "",
                if (c.sdpMLineIndex != null) (c.sdpMLineIndex as Int) else -1,
                if (c.usernameFragment != null) (c.usernameFragment as String) else ""
            )
        }
    }
    pc.ondatachannel = { ev: dynamic ->
        val dc: dynamic = ev.channel
        val idVal = if (dc.id != null) (dc.id as Int) else -1
        val maxLife = if (dc.maxPacketLifeTime != null) (dc.maxPacketLifeTime as Int) else -1
        val maxRetrans = if (dc.maxRetransmits != null) (dc.maxRetransmits as Int) else -1
        onDataChannel(
            JsWebRtcBox(dc),
            if (dc.label != null) (dc.label as String) else "",
            dc.ordered != false,
            maxLife,
            maxRetrans,
            if (dc.protocol != null) (dc.protocol as String) else "",
            dc.negotiated == true,
            idVal,
            if (dc.readyState != null) (dc.readyState as String) else "connecting"
        )
    }
    pc.onnegotiationneeded = { _: dynamic -> onNegotiationNeeded() }
    pc.onicecandidateerror = { ev: dynamic ->
        val code = if (ev != null && ev.errorCode != null) "${ev.errorCode}" else "ice-error"
        val txt = if (ev != null && ev.errorText != null) (ev.errorText as String) else "ICE candidate error"
        onIceCandidateError("$code: $txt")
    }
    return JsWebRtcBox(pc)
}

internal actual fun webBridgeAttachDataChannel(
    dcHandle: Any,
    onOpen: (Int) -> Unit,
    onClosing: () -> Unit,
    onClose: () -> Unit,
    onError: (String) -> Unit,
    onText: (String) -> Unit,
    onBinary: (ByteArray) -> Unit
) {
    val dc: dynamic = (dcHandle as JsWebRtcBox).ref
    dc.binaryType = "arraybuffer"
    dc.onopen = { _: dynamic ->
        val idVal = if (dc.id != null) (dc.id as Int) else -1
        onOpen(idVal)
    }
    dc.onclosing = { _: dynamic -> onClosing() }
    dc.onclose = { _: dynamic -> onClose() }
    dc.onerror = { ev: dynamic ->
        val msg = js("(ev && ev.error && ev.error.message) ? String(ev.error.message) : 'RTCDataChannel error'") as String
        onError(msg)
    }
    dc.onmessage = { ev: dynamic ->
        val d: dynamic = ev.data
        if (js("typeof d === 'string'") as Boolean) {
            onText(d as String)
        } else if (js("d instanceof ArrayBuffer") as Boolean) {
            onBinary(uint8ArrayToBytes(js("new Uint8Array(d)")))
        } else if (js("ArrayBuffer.isView(d)") as Boolean) {
            onBinary(uint8ArrayToBytes(js("new Uint8Array(d.buffer, d.byteOffset, d.byteLength)")))
        } else if (js("d != null && typeof d.arrayBuffer === 'function'") as Boolean) {
            d.arrayBuffer().then({ buf: dynamic ->
                onBinary(uint8ArrayToBytes(js("new Uint8Array(buf)")))
            })
        }
    }
}

private fun uint8ArrayToBytes(u8: dynamic): ByteArray {
    val len = u8.length as Int
    return ByteArray(len) { i -> (u8[i] as Int).toByte() }
}

private fun bytesToUint8Array(bytes: ByteArray): dynamic {
    val u8: dynamic = js("new Uint8Array(bytes.length)")
    for (i in bytes.indices) {
        u8[i] = bytes[i].toInt() and 0xFF
    }
    return u8
}

private fun jsErrorMessage(err: dynamic): String =
    js("(err && err.message) ? String(err.message) : String(err)") as String

internal actual fun webBridgeCreateOffer(
    peerHandle: Any,
    iceRestart: Boolean,
    onSuccess: (String, String) -> Unit,
    onError: (String) -> Unit
) {
    val pc: dynamic = (peerHandle as JsWebRtcBox).ref
    val opts: dynamic = if (iceRestart) js("({ iceRestart: true })") else js("({})")
    pc.createOffer(opts).then(
        { desc: dynamic -> onSuccess(desc.type as String, desc.sdp as String) },
        { err: dynamic -> onError(jsErrorMessage(err)) }
    )
}

internal actual fun webBridgeCreateAnswer(
    peerHandle: Any,
    onSuccess: (String, String) -> Unit,
    onError: (String) -> Unit
) {
    val pc: dynamic = (peerHandle as JsWebRtcBox).ref
    pc.createAnswer().then(
        { desc: dynamic -> onSuccess(desc.type as String, desc.sdp as String) },
        { err: dynamic -> onError(jsErrorMessage(err)) }
    )
}

internal actual fun webBridgeSetLocalDescription(
    peerHandle: Any,
    hasDescription: Boolean,
    type: String,
    sdp: String,
    onSuccess: () -> Unit,
    onError: (String) -> Unit
) {
    val pc: dynamic = (peerHandle as JsWebRtcBox).ref
    val promise: dynamic = if (hasDescription) {
        val desc: dynamic = js("({ type: type, sdp: sdp })")
        pc.setLocalDescription(desc)
    } else {
        pc.setLocalDescription()
    }
    promise.then(
        { _: dynamic -> onSuccess() },
        { err: dynamic -> onError(jsErrorMessage(err)) }
    )
}

internal actual fun webBridgeSetRemoteDescription(
    peerHandle: Any,
    type: String,
    sdp: String,
    onSuccess: () -> Unit,
    onError: (String) -> Unit
) {
    val pc: dynamic = (peerHandle as JsWebRtcBox).ref
    val desc: dynamic = js("({ type: type, sdp: sdp })")
    pc.setRemoteDescription(desc).then(
        { _: dynamic -> onSuccess() },
        { err: dynamic -> onError(jsErrorMessage(err)) }
    )
}

internal actual fun webBridgeAddIceCandidate(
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
) {
    val pc: dynamic = (peerHandle as JsWebRtcBox).ref
    val promise: dynamic = if (!hasCandidate) {
        pc.addIceCandidate(null)
    } else {
        val init: dynamic = js("({})")
        init.candidate = candidate
        if (hasSdpMid) init.sdpMid = sdpMid
        if (hasSdpMLineIndex) init.sdpMLineIndex = sdpMLineIndex
        if (hasUsernameFragment) init.usernameFragment = usernameFragment
        pc.addIceCandidate(init)
    }
    promise.then(
        { _: dynamic -> onSuccess() },
        { err: dynamic -> onError(jsErrorMessage(err)) }
    )
}

internal actual fun webBridgeCreateDataChannel(
    peerHandle: Any,
    label: String,
    ordered: Boolean,
    maxPacketLifeTime: Int,
    maxRetransmits: Int,
    protocol: String,
    negotiated: Boolean,
    id: Int
): Any {
    val pc: dynamic = (peerHandle as JsWebRtcBox).ref
    val init: dynamic = js("({})")
    init.ordered = ordered
    if (maxPacketLifeTime >= 0) init.maxPacketLifeTime = maxPacketLifeTime
    if (maxRetransmits >= 0) init.maxRetransmits = maxRetransmits
    if (protocol.isNotEmpty()) init.protocol = protocol
    init.negotiated = negotiated
    if (id >= 0) init.id = id
    return JsWebRtcBox(pc.createDataChannel(label, init))
}

internal actual fun webBridgeGetDataChannelId(dcHandle: Any): Int {
    val dc: dynamic = (dcHandle as JsWebRtcBox).ref
    return if (dc.id != null) (dc.id as Int) else -1
}

internal actual fun webBridgeDataChannelSendText(dcHandle: Any, text: String) {
    (dcHandle as JsWebRtcBox).ref.send(text)
}

internal actual fun webBridgeDataChannelSendBinary(dcHandle: Any, bytes: ByteArray) {
    (dcHandle as JsWebRtcBox).ref.send(bytesToUint8Array(bytes))
}

internal actual fun webBridgeDataChannelClose(dcHandle: Any) {
    (dcHandle as JsWebRtcBox).ref.close()
}

internal actual fun webBridgeSetConfiguration(
    peerHandle: Any,
    iceServersArr: Any,
    iceTransportPolicy: String,
    bundlePolicy: String,
    rtcpMuxPolicy: String,
    iceCandidatePoolSize: Int
) {
    val pc: dynamic = (peerHandle as JsWebRtcBox).ref
    val cfg = buildJsRtcConfig(
        iceServersArr = iceServersArr,
        iceTransportPolicy = iceTransportPolicy,
        bundlePolicy = bundlePolicy,
        rtcpMuxPolicy = rtcpMuxPolicy,
        iceCandidatePoolSize = iceCandidatePoolSize
    )
    pc.setConfiguration(cfg)
}

internal actual fun webBridgeRestartIce(peerHandle: Any) {
    val pc: dynamic = (peerHandle as JsWebRtcBox).ref
    if (js("typeof pc.restartIce === 'function'") as Boolean) {
        pc.restartIce()
    }
}

internal actual fun webBridgeClosePeer(peerHandle: Any) {
    (peerHandle as JsWebRtcBox).ref.close()
}

internal actual fun webBridgeGetPeerStates(peerHandle: Any): String {
    val pc: dynamic = (peerHandle as JsWebRtcBox).ref
    val s = if (pc.signalingState != null) (pc.signalingState as String) else "stable"
    val g = if (pc.iceGatheringState != null) (pc.iceGatheringState as String) else "new"
    val i = if (pc.iceConnectionState != null) (pc.iceConnectionState as String) else "new"
    val c = if (pc.connectionState != null) (pc.connectionState as String) else i
    return "$s|$g|$i|$c"
}

internal actual fun webBridgeGetDescription(
    peerHandle: Any,
    slot: String,
    outCallback: (String, String) -> Unit
): Boolean {
    val pc: dynamic = (peerHandle as JsWebRtcBox).ref
    val desc: dynamic = pc[slot]
    if (desc == null) return false
    outCallback(desc.type as String, desc.sdp as String)
    return true
}

internal actual fun webBridgeGetStats(
    peerHandle: Any,
    onEntry: (String, Double, String, String) -> Unit,
    onDone: () -> Unit,
    onError: (String) -> Unit
) {
    val pc: dynamic = (peerHandle as JsWebRtcBox).ref
    pc.getStats().then(
        { report: dynamic ->
            report.forEach { stat: dynamic, id: dynamic ->
                val statId = id as String
                val ts = if (stat.timestamp != null) (stat.timestamp as Double) else 0.0
                val statType = if (stat.type != null) (stat.type as String) else "unknown"
                val pairs = js(
                    "Object.entries(stat).filter(([,v]) => typeof v === 'string' || typeof v === 'number' || typeof v === 'boolean').map(([k,v]) => k + '=' + String(v)).join('\\n')"
                ) as String
                onEntry(statId, ts, statType, pairs)
            }
            onDone()
        },
        { err: dynamic -> onError(jsErrorMessage(err)) }
    )
}
