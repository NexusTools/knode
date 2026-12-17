package com.nexustools.knode.webrtc

/**
 * Genuine RFC 4566 / JSEP SDP parser and serializer supporting `v=`, `o=`, `s=`, `t=`, `c=`,
 * `a=group:BUNDLE`, `a=msid-semantic`, `m=application`/`audio`/`video`, `a=ice-ufrag`, `a=ice-pwd`,
 * `a=ice-options`, `a=fingerprint`, `a=setup`, `a=mid`, `a=sctp-port`, `a=max-message-size`,
 * `a=rtcp-mux`, `a=sendrecv`/`sendonly`/`recvonly`/`inactive`, `a=candidate:...`, and
 * `a=end-of-candidates`.
 */
object SdpParser {

    fun parse(sdp: String): SdpDocument {
        val lines = sdp.replace("\r\n", "\n").replace("\r", "\n").split('\n')

        var version = 0
        var originUsername = "-"
        var sessionId = "0"
        var sessionVersion = 2L
        var originAddress = "127.0.0.1"
        var sessionName = "-"
        var timing = "0 0"
        var sessionConnAddr: String? = null
        val bundleMids = ArrayList<String>()
        var msidSemantic = "WMS *"
        var sessionIceUfrag: String? = null
        var sessionIcePwd: String? = null
        var sessionFpAlg: String? = null
        var sessionFpVal: String? = null
        val extraSessionAttrs = ArrayList<String>()
        val mediaSections = ArrayList<SdpMediaSection>()

        var curKind: String? = null
        var curPort = 9
        var curProto = "UDP/DTLS/SCTP"
        var curFormats: List<String> = emptyList()
        var curConnAddr: String? = null
        var curMid: String? = null
        var curUfrag: String? = null
        var curPwd: String? = null
        val curIceOpts = ArrayList<String>()
        var curFpAlg: String? = null
        var curFpVal: String? = null
        var curSetup: String? = null
        var curDirection: RtcRtpTransceiverDirection? = null
        var curRtcpMux = false
        var curSctpPort: Int? = null
        var curMaxMsgSize: Long? = null
        var curMsid: String? = null
        val curRtpmaps = ArrayList<String>()
        val curFmtps = ArrayList<String>()
        val curSsrcs = ArrayList<String>()
        val curCandidates = ArrayList<RtcIceCandidate>()
        var curEndOfCandidates = false
        val curExtraAttrs = ArrayList<String>()

        fun flushMediaSection() {
            val kind = curKind ?: return
            val mLineIndex = mediaSections.size
            val resolvedMid = curMid ?: mLineIndex.toString()
            val resolvedCandidates = curCandidates.map { cand ->
                cand.copy(
                    sdpMid = cand.sdpMid ?: resolvedMid,
                    sdpMLineIndex = cand.sdpMLineIndex ?: mLineIndex,
                    usernameFragment = cand.usernameFragment ?: (curUfrag ?: sessionIceUfrag)
                )
            }
            mediaSections.add(
                SdpMediaSection(
                    kind = kind,
                    port = curPort,
                    protocol = curProto,
                    formats = curFormats,
                    connectionAddress = curConnAddr ?: sessionConnAddr,
                    mid = curMid,
                    iceUfrag = curUfrag ?: sessionIceUfrag,
                    icePwd = curPwd ?: sessionIcePwd,
                    iceOptions = curIceOpts.toList(),
                    fingerprintAlgorithm = curFpAlg ?: sessionFpAlg,
                    fingerprintValue = curFpVal ?: sessionFpVal,
                    setup = curSetup,
                    direction = curDirection,
                    rtcpMux = curRtcpMux,
                    sctpPort = curSctpPort,
                    maxMessageSize = curMaxMsgSize,
                    msid = curMsid,
                    rtpmaps = curRtpmaps.toList(),
                    fmtps = curFmtps.toList(),
                    ssrcs = curSsrcs.toList(),
                    candidates = resolvedCandidates,
                    endOfCandidates = curEndOfCandidates,
                    extraAttributes = curExtraAttrs.toList()
                )
            )
            curKind = null
            curConnAddr = null
            curMid = null
            curUfrag = null
            curPwd = null
            curIceOpts.clear()
            curFpAlg = null
            curFpVal = null
            curSetup = null
            curDirection = null
            curRtcpMux = false
            curSctpPort = null
            curMaxMsgSize = null
            curMsid = null
            curRtpmaps.clear()
            curFmtps.clear()
            curSsrcs.clear()
            curCandidates.clear()
            curEndOfCandidates = false
            curExtraAttrs.clear()
        }

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.length < 2 || line[1] != '=') continue
            val type = line[0]
            val value = line.substring(2)

            when (type) {
                'v' -> if (curKind == null) {
                    version = value.toIntOrNull() ?: 0
                }
                'o' -> if (curKind == null) {
                    val parts = value.split(Regex("\\s+"))
                    if (parts.size >= 6) {
                        originUsername = parts[0]
                        sessionId = parts[1]
                        sessionVersion = parts[2].toLongOrNull() ?: 2L
                        originAddress = parts[5]
                    }
                }
                's' -> if (curKind == null) {
                    sessionName = value
                }
                't' -> if (curKind == null) {
                    timing = value
                }
                'c' -> {
                    val parts = value.split(Regex("\\s+"))
                    val addr = parts.lastOrNull()
                    if (curKind == null) {
                        sessionConnAddr = addr
                    } else {
                        curConnAddr = addr
                    }
                }
                'm' -> {
                    flushMediaSection()
                    val parts = value.split(Regex("\\s+"))
                    if (parts.size >= 3) {
                        curKind = parts[0].lowercase()
                        curPort = parts[1].toIntOrNull() ?: 9
                        curProto = parts[2]
                        curFormats = if (parts.size > 3) parts.drop(3) else emptyList()
                    }
                }
                'a' -> {
                    if (curKind == null) {
                        when {
                            value.startsWith("group:BUNDLE", ignoreCase = true) -> {
                                val mids = value.substringAfter(':').trim().split(Regex("\\s+")).drop(1)
                                bundleMids.addAll(mids.filter { it.isNotEmpty() })
                            }
                            value.startsWith("msid-semantic:", ignoreCase = true) -> {
                                msidSemantic = value.substringAfter(':').trim()
                            }
                            value.startsWith("ice-ufrag:", ignoreCase = true) -> {
                                sessionIceUfrag = value.substringAfter(':').trim()
                            }
                            value.startsWith("ice-pwd:", ignoreCase = true) -> {
                                sessionIcePwd = value.substringAfter(':').trim()
                            }
                            value.startsWith("fingerprint:", ignoreCase = true) -> {
                                val fp = value.substringAfter(':').trim()
                                sessionFpAlg = fp.substringBefore(' ').lowercase()
                                sessionFpVal = fp.substringAfter(' ', "").trim().uppercase()
                            }
                            else -> extraSessionAttrs.add(value)
                        }
                    } else {
                        when {
                            value.startsWith("mid:", ignoreCase = true) -> {
                                curMid = value.substringAfter(':').trim()
                            }
                            value.startsWith("ice-ufrag:", ignoreCase = true) -> {
                                curUfrag = value.substringAfter(':').trim()
                            }
                            value.startsWith("ice-pwd:", ignoreCase = true) -> {
                                curPwd = value.substringAfter(':').trim()
                            }
                            value.startsWith("ice-options:", ignoreCase = true) -> {
                                curIceOpts.addAll(
                                    value.substringAfter(':').trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                                )
                            }
                            value.startsWith("fingerprint:", ignoreCase = true) -> {
                                val fp = value.substringAfter(':').trim()
                                curFpAlg = fp.substringBefore(' ').lowercase()
                                curFpVal = fp.substringAfter(' ', "").trim().uppercase()
                            }
                            value.startsWith("setup:", ignoreCase = true) -> {
                                curSetup = value.substringAfter(':').trim().lowercase()
                            }
                            value.equals("sendrecv", ignoreCase = true) -> curDirection = RtcRtpTransceiverDirection.SENDRECV
                            value.equals("sendonly", ignoreCase = true) -> curDirection = RtcRtpTransceiverDirection.SENDONLY
                            value.equals("recvonly", ignoreCase = true) -> curDirection = RtcRtpTransceiverDirection.RECVONLY
                            value.equals("inactive", ignoreCase = true) -> curDirection = RtcRtpTransceiverDirection.INACTIVE
                            value.equals("rtcp-mux", ignoreCase = true) -> curRtcpMux = true
                            value.startsWith("sctp-port:", ignoreCase = true) -> {
                                curSctpPort = value.substringAfter(':').trim().toIntOrNull()
                            }
                            value.startsWith("max-message-size:", ignoreCase = true) -> {
                                curMaxMsgSize = value.substringAfter(':').trim().toLongOrNull()
                            }
                            value.startsWith("msid:", ignoreCase = true) -> {
                                curMsid = value.substringAfter(':').trim()
                            }
                            value.startsWith("rtpmap:", ignoreCase = true) -> {
                                curRtpmaps.add(value.substringAfter(':').trim())
                            }
                            value.startsWith("fmtp:", ignoreCase = true) -> {
                                curFmtps.add(value.substringAfter(':').trim())
                            }
                            value.startsWith("ssrc:", ignoreCase = true) -> {
                                curSsrcs.add(value.substringAfter(':').trim())
                            }
                            value.startsWith("candidate:", ignoreCase = true) -> {
                                val parsed = parseCandidateLine(
                                    rawLine = value,
                                    sdpMid = curMid ?: mediaSections.size.toString(),
                                    sdpMLineIndex = mediaSections.size,
                                    ufrag = curUfrag ?: sessionIceUfrag
                                )
                                if (parsed != null) {
                                    curCandidates.add(parsed)
                                }
                            }
                            value.equals("end-of-candidates", ignoreCase = true) -> {
                                curEndOfCandidates = true
                            }
                            else -> curExtraAttrs.add(value)
                        }
                    }
                }
            }
        }
        flushMediaSection()

        return SdpDocument(
            version = version,
            originUsername = originUsername,
            sessionId = sessionId,
            sessionVersion = sessionVersion,
            originAddress = originAddress,
            sessionName = sessionName,
            timing = timing,
            connectionAddress = sessionConnAddr,
            bundleMids = bundleMids,
            msidSemantic = msidSemantic,
            sessionIceUfrag = sessionIceUfrag,
            sessionIcePwd = sessionIcePwd,
            sessionFingerprintAlgorithm = sessionFpAlg,
            sessionFingerprintValue = sessionFpVal,
            mediaSections = mediaSections,
            extraSessionAttributes = extraSessionAttrs
        )
    }

    fun serialize(doc: SdpDocument): String = buildString {
        append("v=").append(doc.version).append("\r\n")
        append("o=").append(doc.originUsername).append(' ')
            .append(doc.sessionId).append(' ')
            .append(doc.sessionVersion).append(" IN IP4 ")
            .append(doc.originAddress).append("\r\n")
        append("s=").append(doc.sessionName).append("\r\n")
        append("t=").append(doc.timing).append("\r\n")
        doc.connectionAddress?.let {
            append("c=IN IP4 ").append(it).append("\r\n")
        }
        val mids = if (doc.bundleMids.isNotEmpty()) {
            doc.bundleMids
        } else {
            doc.mediaSections.mapIndexedNotNull { idx, m -> m.mid ?: idx.toString() }
        }
        if (mids.isNotEmpty()) {
            append("a=group:BUNDLE ").append(mids.joinToString(" ")).append("\r\n")
        }
        if (doc.msidSemantic.isNotBlank()) {
            append("a=msid-semantic: ").append(doc.msidSemantic).append("\r\n")
        }
        doc.sessionIceUfrag?.let { append("a=ice-ufrag:").append(it).append("\r\n") }
        doc.sessionIcePwd?.let { append("a=ice-pwd:").append(it).append("\r\n") }
        if (doc.sessionFingerprintAlgorithm != null && doc.sessionFingerprintValue != null) {
            append("a=fingerprint:").append(doc.sessionFingerprintAlgorithm)
                .append(' ').append(doc.sessionFingerprintValue).append("\r\n")
        }
        for (extra in doc.extraSessionAttributes) {
            append("a=").append(extra).append("\r\n")
        }

        for ((idx, m) in doc.mediaSections.withIndex()) {
            val fmts = if (m.formats.isNotEmpty()) " ${m.formats.joinToString(" ")}" else ""
            append("m=").append(m.kind).append(' ').append(m.port).append(' ').append(m.protocol).append(fmts).append("\r\n")
            m.connectionAddress?.let {
                append("c=IN IP4 ").append(it).append("\r\n")
            }
            m.iceUfrag?.let { append("a=ice-ufrag:").append(it).append("\r\n") }
            m.icePwd?.let { append("a=ice-pwd:").append(it).append("\r\n") }
            if (m.iceOptions.isNotEmpty()) {
                append("a=ice-options:").append(m.iceOptions.joinToString(" ")).append("\r\n")
            }
            if (m.fingerprintAlgorithm != null && m.fingerprintValue != null) {
                append("a=fingerprint:").append(m.fingerprintAlgorithm)
                    .append(' ').append(m.fingerprintValue).append("\r\n")
            }
            m.setup?.let { append("a=setup:").append(it).append("\r\n") }
            append("a=mid:").append(m.mid ?: idx.toString()).append("\r\n")
            m.direction?.let {
                if (it != RtcRtpTransceiverDirection.STOPPED) {
                    append("a=").append(it.wireValue).append("\r\n")
                }
            }
            if (m.rtcpMux) {
                append("a=rtcp-mux\r\n")
            }
            m.msid?.let { append("a=msid:").append(it).append("\r\n") }
            for (rtpmap in m.rtpmaps) {
                append("a=rtpmap:").append(rtpmap).append("\r\n")
            }
            for (fmtp in m.fmtps) {
                append("a=fmtp:").append(fmtp).append("\r\n")
            }
            for (ssrc in m.ssrcs) {
                append("a=ssrc:").append(ssrc).append("\r\n")
            }
            m.sctpPort?.let { append("a=sctp-port:").append(it).append("\r\n") }
            m.maxMessageSize?.let { append("a=max-message-size:").append(it).append("\r\n") }
            for (cand in m.candidates) {
                val raw = cand.candidate.removePrefix("a=").trim()
                if (raw.isNotEmpty()) {
                    append("a=").append(raw).append("\r\n")
                }
            }
            if (m.endOfCandidates) {
                append("a=end-of-candidates\r\n")
            }
            for (extra in m.extraAttributes) {
                append("a=").append(extra).append("\r\n")
            }
        }
    }

    fun parseCandidateLine(
        rawLine: String,
        sdpMid: String? = "0",
        sdpMLineIndex: Int? = 0,
        ufrag: String? = null
    ): RtcIceCandidate? {
        val trimmed = rawLine.trim().removePrefix("a=").trim()
        if (trimmed.isEmpty()) return null
        val body = if (trimmed.startsWith("candidate:", ignoreCase = true)) {
            trimmed.substring(10)
        } else {
            return null
        }
        val tokens = body.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.size < 8) return null

        val foundation = tokens[0]
        val component = tokens[1].toIntOrNull() ?: 1
        val protocol = tokens[2].lowercase()
        val priority = tokens[3].toLongOrNull() ?: 0L
        val address = tokens[4]
        val port = tokens[5].toIntOrNull() ?: return null

        var candType: String? = null
        var raddr: String? = null
        var rport: Int? = null
        var parsedUfrag: String? = ufrag
        var idx = 6
        while (idx + 1 < tokens.size) {
            when (tokens[idx].lowercase()) {
                "typ" -> candType = tokens[idx + 1].lowercase()
                "raddr" -> raddr = tokens[idx + 1]
                "rport" -> rport = tokens[idx + 1].toIntOrNull()
                "ufrag" -> parsedUfrag = tokens[idx + 1]
            }
            idx += 2
        }

        return RtcIceCandidate(
            candidate = "candidate:$body",
            sdpMid = sdpMid,
            sdpMLineIndex = sdpMLineIndex,
            usernameFragment = parsedUfrag,
            foundation = foundation,
            component = component,
            protocol = protocol,
            priority = priority,
            address = address,
            port = port,
            type = candType,
            relatedAddress = raddr,
            relatedPort = rport
        )
    }

    fun formatHostCandidateString(
        foundation: String,
        component: Int,
        protocol: String,
        priority: Long,
        address: String,
        port: Int
    ): String = formatCandidateString(
        foundation = foundation,
        component = component,
        protocol = protocol,
        priority = priority,
        address = address,
        port = port,
        type = "host"
    )

    fun formatSrflxCandidateString(
        foundation: String,
        component: Int,
        protocol: String,
        priority: Long,
        address: String,
        port: Int,
        relatedAddress: String,
        relatedPort: Int
    ): String = formatCandidateString(
        foundation = foundation,
        component = component,
        protocol = protocol,
        priority = priority,
        address = address,
        port = port,
        type = "srflx",
        relatedAddress = relatedAddress,
        relatedPort = relatedPort
    )

    fun formatRelayCandidateString(
        foundation: String,
        component: Int,
        protocol: String,
        priority: Long,
        address: String,
        port: Int,
        relatedAddress: String,
        relatedPort: Int
    ): String = formatCandidateString(
        foundation = foundation,
        component = component,
        protocol = protocol,
        priority = priority,
        address = address,
        port = port,
        type = "relay",
        relatedAddress = relatedAddress,
        relatedPort = relatedPort
    )

    private fun formatCandidateString(
        foundation: String,
        component: Int,
        protocol: String,
        priority: Long,
        address: String,
        port: Int,
        type: String,
        relatedAddress: String? = null,
        relatedPort: Int? = null
    ): String {
        val base = "candidate:$foundation $component $protocol $priority $address $port typ $type"
        return if (relatedAddress != null && relatedPort != null) {
            "$base raddr $relatedAddress rport $relatedPort"
        } else {
            base
        }
    }
}
