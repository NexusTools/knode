@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.webrtc.internal

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import kotlin.JsFun
import kotlin.js.JsAny

private class WasmWebRtcBox(val ref: JsAny)

@JsFun("() => typeof globalThis !== 'undefined' && typeof globalThis.RTCPeerConnection === 'function'")
private external fun wasmHasRtcPeerConnection(): Boolean

@JsFun("() => typeof globalThis !== 'undefined' && typeof globalThis.RTCPeerConnection === 'function' && typeof globalThis.RTCPeerConnection.generateCertificate === 'function'")
private external fun wasmHasGenerateCertificate(): Boolean

@JsFun("() => (typeof globalThis !== 'undefined' && globalThis.crypto != null && typeof globalThis.crypto.randomUUID === 'function') ? globalThis.crypto.randomUUID() : ''")
private external fun wasmCryptoRandomUuidOrEmpty(): String

@JsFun(
    "() => { if (typeof globalThis === 'undefined' || globalThis.crypto == null || typeof globalThis.crypto.getRandomValues !== 'function') return ''; " +
        "const b = new Uint8Array(16); globalThis.crypto.getRandomValues(b); " +
        "b[6] = (b[6] & 0x0f) | 0x40; b[8] = (b[8] & 0x3f) | 0x80; " +
        "const h = Array.from(b, x => x.toString(16).padStart(2, '0')).join(''); " +
        "return h.slice(0,8)+'-'+h.slice(8,12)+'-'+h.slice(12,16)+'-'+h.slice(16,20)+'-'+h.slice(20); }"
)
private external fun wasmRandomUuidFallbackOrEmpty(): String

@JsFun(
    "(alg, curve, onSuccess, onError) => { " +
        "const norm = alg.trim().toUpperCase(); " +
        "const keygen = norm.startsWith('RSA') " +
        "? { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256', modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]) } " +
        ": { name: 'ECDSA', namedCurve: curve }; " +
        "globalThis.RTCPeerConnection.generateCertificate(keygen).then(" +
        "cert => { const fps = cert.getFingerprints(); const fp = fps && fps.length > 0 ? fps[0] : null; " +
        "onSuccess(fp && fp.algorithm ? fp.algorithm : 'sha-256', fp && fp.value ? fp.value.toUpperCase() : '', Number(cert.expires || 0)); }, " +
        "err => onError(err && err.message ? String(err.message) : String(err))" +
        "); }"
)
private external fun wasmGenerateCertificate(
    alg: String,
    curve: String,
    onSuccess: (String, String, Double) -> Unit,
    onError: (String) -> Unit
)

@JsFun("() => []")
private external fun wasmNewArray(): JsAny

@JsFun("(arr, val) => { arr.push(val); }")
private external fun wasmPushString(arr: JsAny, value: String)

@JsFun(
    "(arr, urlsArr, hasUser, user, hasCred, cred, credType) => { " +
        "const e = { urls: urlsArr }; if (hasUser) e.username = user; if (hasCred) e.credential = cred; " +
        "if (credType.length > 0) e.credentialType = credType; arr.push(e); }"
)
private external fun wasmPushIceServer(
    arr: JsAny,
    urlsArr: JsAny,
    hasUser: Boolean,
    user: String,
    hasCred: Boolean,
    cred: String,
    credType: String
)

@JsFun(
    "(iceServers, icePolicy, bundlePolicy, rtcpPolicy, poolSize, onSig, onIceGather, onIceConn, onConn, onCand, onDc, onNeg, onCandErr) => { " +
        "const pc = new globalThis.RTCPeerConnection({ iceServers, iceTransportPolicy: icePolicy, bundlePolicy, rtcpMuxPolicy: rtcpPolicy, iceCandidatePoolSize: poolSize }); " +
        "pc.onsignalingstatechange = () => onSig(pc.signalingState || 'stable'); " +
        "pc.onicegatheringstatechange = () => onIceGather(pc.iceGatheringState || 'new'); " +
        "pc.oniceconnectionstatechange = () => onIceConn(pc.iceConnectionState || 'new'); " +
        "pc.onconnectionstatechange = () => onConn(pc.connectionState || pc.iceConnectionState || 'new'); " +
        "pc.onicecandidate = (ev) => { const c = ev && ev.candidate; " +
        "if (!c) { onCand(false, '', '', -1, ''); } " +
        "else { onCand(true, c.candidate || '', c.sdpMid || '', c.sdpMLineIndex != null ? (c.sdpMLineIndex | 0) : -1, c.usernameFragment || ''); } }; " +
        "pc.ondatachannel = (ev) => { const dc = ev.channel; " +
        "onDc(dc, dc.label || '', dc.ordered !== false, dc.maxPacketLifeTime != null ? (dc.maxPacketLifeTime | 0) : -1, " +
        "dc.maxRetransmits != null ? (dc.maxRetransmits | 0) : -1, dc.protocol || '', dc.negotiated === true, " +
        "dc.id != null ? (dc.id | 0) : -1, dc.readyState || 'connecting'); }; " +
        "pc.onnegotiationneeded = () => onNeg(); " +
        "pc.onicecandidateerror = (ev) => { const code = ev && ev.errorCode != null ? String(ev.errorCode) : 'ice-error'; " +
        "const txt = ev && ev.errorText ? ev.errorText : 'ICE candidate error'; onCandErr(code + ': ' + txt); }; " +
        "return pc; }"
)
private external fun wasmCreatePeerConnection(
    iceServers: JsAny,
    icePolicy: String,
    bundlePolicy: String,
    rtcpPolicy: String,
    poolSize: Int,
    onSig: (String) -> Unit,
    onIceGather: (String) -> Unit,
    onIceConn: (String) -> Unit,
    onConn: (String) -> Unit,
    onCand: (Boolean, String, String, Int, String) -> Unit,
    onDc: (JsAny, String, Boolean, Int, Int, String, Boolean, Int, String) -> Unit,
    onNeg: () -> Unit,
    onCandErr: (String) -> Unit
): JsAny

@JsFun(
    "(dc, onOpen, onClosing, onClose, onError, onText, onBinaryU8) => { " +
        "dc.binaryType = 'arraybuffer'; " +
        "dc.onopen = () => onOpen(dc.id != null ? (dc.id | 0) : -1); " +
        "dc.onclosing = () => onClosing(); " +
        "dc.onclose = () => onClose(); " +
        "dc.onerror = (ev) => onError(ev && ev.error && ev.error.message ? String(ev.error.message) : 'RTCDataChannel error'); " +
        "dc.onmessage = (ev) => { const d = ev.data; " +
        "if (typeof d === 'string') { onText(d); } " +
        "else if (d instanceof ArrayBuffer) { onBinaryU8(new Uint8Array(d)); } " +
        "else if (ArrayBuffer.isView(d)) { onBinaryU8(new Uint8Array(d.buffer, d.byteOffset, d.byteLength)); } " +
        "else if (d != null && typeof d.arrayBuffer === 'function') { d.arrayBuffer().then(buf => onBinaryU8(new Uint8Array(buf))); } }; }"
)
private external fun wasmAttachDataChannel(
    dc: JsAny,
    onOpen: (Int) -> Unit,
    onClosing: () -> Unit,
    onClose: () -> Unit,
    onError: (String) -> Unit,
    onText: (String) -> Unit,
    onBinaryU8: (JsAny) -> Unit
)

@JsFun("(len) => new Uint8Array(len)")
private external fun wasmNewUint8Array(len: Int): JsAny

@JsFun("(u8, i, v) => { u8[i] = v; }")
private external fun wasmSetUint8(u8: JsAny, i: Int, v: Int)

@JsFun("(u8) => u8.length | 0")
private external fun wasmUint8Length(u8: JsAny): Int

@JsFun("(u8, i) => u8[i] | 0")
private external fun wasmUint8Get(u8: JsAny, i: Int): Int

@JsFun(
    "(pc, iceRestart, onSuccess, onError) => { " +
        "pc.createOffer(iceRestart ? { iceRestart: true } : {}).then(" +
        "d => onSuccess(d.type, d.sdp), " +
        "err => onError(err && err.message ? String(err.message) : String(err))); }"
)
private external fun wasmCreateOffer(
    pc: JsAny,
    iceRestart: Boolean,
    onSuccess: (String, String) -> Unit,
    onError: (String) -> Unit
)

@JsFun(
    "(pc, onSuccess, onError) => { " +
        "pc.createAnswer().then(" +
        "d => onSuccess(d.type, d.sdp), " +
        "err => onError(err && err.message ? String(err.message) : String(err))); }"
)
private external fun wasmCreateAnswer(
    pc: JsAny,
    onSuccess: (String, String) -> Unit,
    onError: (String) -> Unit
)

@JsFun(
    "(pc, hasDesc, type, sdp, onSuccess, onError) => { " +
        "(hasDesc ? pc.setLocalDescription({ type, sdp }) : pc.setLocalDescription()).then(" +
        "() => onSuccess(), " +
        "err => onError(err && err.message ? String(err.message) : String(err))); }"
)
private external fun wasmSetLocalDescription(
    pc: JsAny,
    hasDesc: Boolean,
    type: String,
    sdp: String,
    onSuccess: () -> Unit,
    onError: (String) -> Unit
)

@JsFun(
    "(pc, type, sdp, onSuccess, onError) => { " +
        "pc.setRemoteDescription({ type, sdp }).then(" +
        "() => onSuccess(), " +
        "err => onError(err && err.message ? String(err.message) : String(err))); }"
)
private external fun wasmSetRemoteDescription(
    pc: JsAny,
    type: String,
    sdp: String,
    onSuccess: () -> Unit,
    onError: (String) -> Unit
)

@JsFun(
    "(pc, hasCand, cand, hasMid, mid, hasMLine, mLine, hasUfrag, ufrag, onSuccess, onError) => { " +
        "let p; if (!hasCand) { p = pc.addIceCandidate(null); } else { " +
        "const init = { candidate: cand }; " +
        "if (hasMid) init.sdpMid = mid; " +
        "if (hasMLine) init.sdpMLineIndex = mLine; " +
        "if (hasUfrag) init.usernameFragment = ufrag; " +
        "p = pc.addIceCandidate(init); } " +
        "p.then(() => onSuccess(), err => onError(err && err.message ? String(err.message) : String(err))); }"
)
private external fun wasmAddIceCandidate(
    pc: JsAny,
    hasCand: Boolean,
    cand: String,
    hasMid: Boolean,
    mid: String,
    hasMLine: Boolean,
    mLine: Int,
    hasUfrag: Boolean,
    ufrag: String,
    onSuccess: () -> Unit,
    onError: (String) -> Unit
)

@JsFun(
    "(pc, label, ordered, maxLife, maxRetrans, protocol, negotiated, id) => { " +
        "const init = { ordered, negotiated }; " +
        "if (maxLife >= 0) init.maxPacketLifeTime = maxLife; " +
        "if (maxRetrans >= 0) init.maxRetransmits = maxRetrans; " +
        "if (protocol.length > 0) init.protocol = protocol; " +
        "if (id >= 0) init.id = id; " +
        "return pc.createDataChannel(label, init); }"
)
private external fun wasmCreateDataChannel(
    pc: JsAny,
    label: String,
    ordered: Boolean,
    maxLife: Int,
    maxRetrans: Int,
    protocol: String,
    negotiated: Boolean,
    id: Int
): JsAny

@JsFun("(dc) => dc.id != null ? (dc.id | 0) : -1")
private external fun wasmGetDataChannelId(dc: JsAny): Int

@JsFun("(dc, text) => { dc.send(text); }")
private external fun wasmDataChannelSendText(dc: JsAny, text: String)

@JsFun("(dc, u8) => { dc.send(u8); }")
private external fun wasmDataChannelSendBinary(dc: JsAny, u8: JsAny)

@JsFun("(dc) => { dc.close(); }")
private external fun wasmDataChannelClose(dc: JsAny)

@JsFun(
    "(pc, iceServers, icePolicy, bundlePolicy, rtcpPolicy, poolSize) => { " +
        "pc.setConfiguration({ iceServers, iceTransportPolicy: icePolicy, bundlePolicy, rtcpMuxPolicy: rtcpPolicy, iceCandidatePoolSize: poolSize }); }"
)
private external fun wasmSetConfiguration(
    pc: JsAny,
    iceServers: JsAny,
    icePolicy: String,
    bundlePolicy: String,
    rtcpPolicy: String,
    poolSize: Int
)

@JsFun("(pc) => { if (typeof pc.restartIce === 'function') pc.restartIce(); }")
private external fun wasmRestartIce(pc: JsAny)

@JsFun("(pc) => { pc.close(); }")
private external fun wasmClosePeer(pc: JsAny)

@JsFun(
    "(pc) => (pc.signalingState || 'stable') + '|' + (pc.iceGatheringState || 'new') + '|' + " +
        "(pc.iceConnectionState || 'new') + '|' + (pc.connectionState || pc.iceConnectionState || 'new')"
)
private external fun wasmGetPeerStates(pc: JsAny): String

@JsFun(
    "(pc, slot, outCb) => { const d = pc[slot]; if (!d) return false; outCb(d.type, d.sdp); return true; }"
)
private external fun wasmGetDescription(pc: JsAny, slot: String, outCb: (String, String) -> Unit): Boolean

@JsFun(
    "(pc, onEntry, onDone, onError) => { " +
        "pc.getStats().then(report => { " +
        "report.forEach((stat, id) => { " +
        "const pairs = Object.entries(stat).filter(([, v]) => typeof v === 'string' || typeof v === 'number' || typeof v === 'boolean')" +
        ".map(([k, v]) => k + '=' + String(v)).join('\\n'); " +
        "onEntry(String(id), Number(stat.timestamp || 0), String(stat.type || 'unknown'), pairs); }); " +
        "onDone(); }, " +
        "err => onError(err && err.message ? String(err.message) : String(err))); }"
)
private external fun wasmGetStats(
    pc: JsAny,
    onEntry: (String, Double, String, String) -> Unit,
    onDone: () -> Unit,
    onError: (String) -> Unit
)

internal actual fun webBridgeHasRtcPeerConnection(): Boolean = wasmHasRtcPeerConnection()

internal actual fun webBridgeHasGenerateCertificate(): Boolean = wasmHasGenerateCertificate()

internal actual fun webBridgeRandomUuid(): String {
    val direct = wasmCryptoRandomUuidOrEmpty()
    if (direct.isNotEmpty()) return direct
    val fallback = wasmRandomUuidFallbackOrEmpty()
    if (fallback.isNotEmpty()) return fallback
    throw KNodeUnsupportedCapabilityException(
        capability = "crypto.randomUUID",
        message = "crypto.randomUUID and crypto.getRandomValues are unavailable in this runtime"
    )
}

internal actual fun webBridgeGenerateCertificate(
    algorithm: String,
    namedCurve: String,
    onSuccess: (String, String, Double) -> Unit,
    onError: (String) -> Unit
) {
    wasmGenerateCertificate(algorithm, namedCurve, onSuccess, onError)
}

internal actual fun webBridgeNewArray(): Any = WasmWebRtcBox(wasmNewArray())

internal actual fun webBridgePushString(arr: Any, value: String) {
    wasmPushString((arr as WasmWebRtcBox).ref, value)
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
    wasmPushIceServer(
        arr = (arr as WasmWebRtcBox).ref,
        urlsArr = (urlsArr as WasmWebRtcBox).ref,
        hasUser = hasUsername,
        user = username,
        hasCred = hasCredential,
        cred = credential,
        credType = credentialType
    )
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
): Any = WasmWebRtcBox(
    wasmCreatePeerConnection(
        iceServers = (iceServersArr as WasmWebRtcBox).ref,
        icePolicy = iceTransportPolicy,
        bundlePolicy = bundlePolicy,
        rtcpPolicy = rtcpMuxPolicy,
        poolSize = iceCandidatePoolSize,
        onSig = onSignalingState,
        onIceGather = onIceGatheringState,
        onIceConn = onIceConnectionState,
        onConn = onConnectionState,
        onCand = onIceCandidate,
        onDc = { dc, label, ordered, maxLife, maxRetrans, protocol, negotiated, id, readyState ->
            onDataChannel(
                WasmWebRtcBox(dc),
                label,
                ordered,
                maxLife,
                maxRetrans,
                protocol,
                negotiated,
                id,
                readyState
            )
        },
        onNeg = onNegotiationNeeded,
        onCandErr = onIceCandidateError
    )
)

internal actual fun webBridgeAttachDataChannel(
    dcHandle: Any,
    onOpen: (Int) -> Unit,
    onClosing: () -> Unit,
    onClose: () -> Unit,
    onError: (String) -> Unit,
    onText: (String) -> Unit,
    onBinary: (ByteArray) -> Unit
) {
    wasmAttachDataChannel(
        dc = (dcHandle as WasmWebRtcBox).ref,
        onOpen = onOpen,
        onClosing = onClosing,
        onClose = onClose,
        onError = onError,
        onText = onText,
        onBinaryU8 = { u8 ->
            val len = wasmUint8Length(u8)
            val bytes = ByteArray(len) { i -> wasmUint8Get(u8, i).toByte() }
            onBinary(bytes)
        }
    )
}

internal actual fun webBridgeCreateOffer(
    peerHandle: Any,
    iceRestart: Boolean,
    onSuccess: (String, String) -> Unit,
    onError: (String) -> Unit
) {
    wasmCreateOffer((peerHandle as WasmWebRtcBox).ref, iceRestart, onSuccess, onError)
}

internal actual fun webBridgeCreateAnswer(
    peerHandle: Any,
    onSuccess: (String, String) -> Unit,
    onError: (String) -> Unit
) {
    wasmCreateAnswer((peerHandle as WasmWebRtcBox).ref, onSuccess, onError)
}

internal actual fun webBridgeSetLocalDescription(
    peerHandle: Any,
    hasDescription: Boolean,
    type: String,
    sdp: String,
    onSuccess: () -> Unit,
    onError: (String) -> Unit
) {
    wasmSetLocalDescription((peerHandle as WasmWebRtcBox).ref, hasDescription, type, sdp, onSuccess, onError)
}

internal actual fun webBridgeSetRemoteDescription(
    peerHandle: Any,
    type: String,
    sdp: String,
    onSuccess: () -> Unit,
    onError: (String) -> Unit
) {
    wasmSetRemoteDescription((peerHandle as WasmWebRtcBox).ref, type, sdp, onSuccess, onError)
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
    wasmAddIceCandidate(
        pc = (peerHandle as WasmWebRtcBox).ref,
        hasCand = hasCandidate,
        cand = candidate,
        hasMid = hasSdpMid,
        mid = sdpMid,
        hasMLine = hasSdpMLineIndex,
        mLine = sdpMLineIndex,
        hasUfrag = hasUsernameFragment,
        ufrag = usernameFragment,
        onSuccess = onSuccess,
        onError = onError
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
): Any = WasmWebRtcBox(
    wasmCreateDataChannel(
        pc = (peerHandle as WasmWebRtcBox).ref,
        label = label,
        ordered = ordered,
        maxLife = maxPacketLifeTime,
        maxRetrans = maxRetransmits,
        protocol = protocol,
        negotiated = negotiated,
        id = id
    )
)

internal actual fun webBridgeGetDataChannelId(dcHandle: Any): Int =
    wasmGetDataChannelId((dcHandle as WasmWebRtcBox).ref)

internal actual fun webBridgeDataChannelSendText(dcHandle: Any, text: String) {
    wasmDataChannelSendText((dcHandle as WasmWebRtcBox).ref, text)
}

internal actual fun webBridgeDataChannelSendBinary(dcHandle: Any, bytes: ByteArray) {
    val u8 = wasmNewUint8Array(bytes.size)
    for (i in bytes.indices) {
        wasmSetUint8(u8, i, bytes[i].toInt() and 0xFF)
    }
    wasmDataChannelSendBinary((dcHandle as WasmWebRtcBox).ref, u8)
}

internal actual fun webBridgeDataChannelClose(dcHandle: Any) {
    wasmDataChannelClose((dcHandle as WasmWebRtcBox).ref)
}

internal actual fun webBridgeSetConfiguration(
    peerHandle: Any,
    iceServersArr: Any,
    iceTransportPolicy: String,
    bundlePolicy: String,
    rtcpMuxPolicy: String,
    iceCandidatePoolSize: Int
) {
    wasmSetConfiguration(
        pc = (peerHandle as WasmWebRtcBox).ref,
        iceServers = (iceServersArr as WasmWebRtcBox).ref,
        icePolicy = iceTransportPolicy,
        bundlePolicy = bundlePolicy,
        rtcpPolicy = rtcpMuxPolicy,
        poolSize = iceCandidatePoolSize
    )
}

internal actual fun webBridgeRestartIce(peerHandle: Any) {
    wasmRestartIce((peerHandle as WasmWebRtcBox).ref)
}

internal actual fun webBridgeClosePeer(peerHandle: Any) {
    wasmClosePeer((peerHandle as WasmWebRtcBox).ref)
}

internal actual fun webBridgeGetPeerStates(peerHandle: Any): String =
    wasmGetPeerStates((peerHandle as WasmWebRtcBox).ref)

internal actual fun webBridgeGetDescription(
    peerHandle: Any,
    slot: String,
    outCallback: (String, String) -> Unit
): Boolean = wasmGetDescription((peerHandle as WasmWebRtcBox).ref, slot, outCallback)

internal actual fun webBridgeGetStats(
    peerHandle: Any,
    onEntry: (String, Double, String, String) -> Unit,
    onDone: () -> Unit,
    onError: (String) -> Unit
) {
    wasmGetStats((peerHandle as WasmWebRtcBox).ref, onEntry, onDone, onError)
}
