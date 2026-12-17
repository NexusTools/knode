package com.nexustools.knode.webrtc

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.modules.crypto.KNodeCrypto

/**
 * Genuine RFC 5389 / RFC 8445 STUN codec supporting Binding Request, Binding Success/Error
 * Response, Magic Cookie (`0x2112A442`), 96-bit transaction IDs, `XOR-MAPPED-ADDRESS`,
 * `USERNAME`, ICE `PRIORITY` / `USE-CANDIDATE` / `ICE-CONTROLLING` / `ICE-CONTROLLED`,
 * `MESSAGE-INTEGRITY` (HMAC-SHA1), and `FINGERPRINT` (CRC-32 XOR `0x5354554E`).
 */
object StunCodec {
    const val MAGIC_COOKIE: Int = 0x2112A442
    const val FINGERPRINT_XOR: Int = 0x5354554E
    const val HEADER_SIZE: Int = 20
    const val TRANSACTION_ID_SIZE: Int = 12

    const val TYPE_BINDING_REQUEST: Int = 0x0001
    const val TYPE_ALLOCATE_REQUEST: Int = 0x0003
    const val TYPE_REFRESH_REQUEST: Int = 0x0004
    const val TYPE_CREATE_PERMISSION_REQUEST: Int = 0x0008
    const val TYPE_BINDING_INDICATION: Int = 0x0011
    const val TYPE_SEND_INDICATION: Int = 0x0016
    const val TYPE_DATA_INDICATION: Int = 0x0017
    const val TYPE_BINDING_RESPONSE: Int = 0x0101
    const val TYPE_ALLOCATE_RESPONSE: Int = 0x0103
    const val TYPE_REFRESH_RESPONSE: Int = 0x0104
    const val TYPE_CREATE_PERMISSION_RESPONSE: Int = 0x0108
    const val TYPE_BINDING_ERROR_RESPONSE: Int = 0x0111
    const val TYPE_ALLOCATE_ERROR_RESPONSE: Int = 0x0113
    const val TYPE_CREATE_PERMISSION_ERROR_RESPONSE: Int = 0x0118

    const val ATTR_MAPPED_ADDRESS: Int = 0x0001
    const val ATTR_USERNAME: Int = 0x0006
    const val ATTR_MESSAGE_INTEGRITY: Int = 0x0008
    const val ATTR_ERROR_CODE: Int = 0x0009
    const val ATTR_LIFETIME: Int = 0x000D
    const val ATTR_XOR_PEER_ADDRESS: Int = 0x0012
    const val ATTR_DATA: Int = 0x0013
    const val ATTR_REALM: Int = 0x0014
    const val ATTR_NONCE: Int = 0x0015
    const val ATTR_XOR_RELAYED_ADDRESS: Int = 0x0016
    const val ATTR_REQUESTED_TRANSPORT: Int = 0x0019
    const val ATTR_XOR_MAPPED_ADDRESS: Int = 0x0020
    const val ATTR_PRIORITY: Int = 0x0024
    const val ATTR_USE_CANDIDATE: Int = 0x0025
    const val ATTR_FINGERPRINT: Int = 0x8028
    const val ATTR_ICE_CONTROLLED: Int = 0x8029
    const val ATTR_ICE_CONTROLLING: Int = 0x802A
    const val TRANSPORT_UDP: Int = 17

    private val MAGIC_BYTES = byteArrayOf(0x21, 0x12, 0xA4.toByte(), 0x42)

    private val CRC32_TABLE = IntArray(256) { i ->
        var c = i
        repeat(8) {
            c = if ((c and 1) != 0) (0xEDB88320.toInt() xor (c ushr 1)) else (c ushr 1)
        }
        c
    }

    fun isStunPacket(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Boolean {
        if (length < HEADER_SIZE || offset < 0 || offset + length > data.size) return false
        // RFC 5389 §6 & RFC 5764 §5.1.2: first two bits must be 00
        if ((data[offset].toInt() and 0xC0) != 0) return false
        return data[offset + 4] == MAGIC_BYTES[0] &&
            data[offset + 5] == MAGIC_BYTES[1] &&
            data[offset + 6] == MAGIC_BYTES[2] &&
            data[offset + 7] == MAGIC_BYTES[3]
    }

    fun generateTransactionId(): ByteArray =
        KNodeCrypto.randomBytes(TRANSACTION_ID_SIZE).toByteArray()

    fun buildBindingRequest(
        transactionId: ByteArray = generateTransactionId(),
        username: String? = null,
        priority: Long? = null,
        useCandidate: Boolean = false,
        iceControlling: ULong? = null,
        iceControlled: ULong? = null,
        integrityKey: ByteArray? = null,
        includeFingerprint: Boolean = true
    ): ByteArray {
        require(transactionId.size == TRANSACTION_ID_SIZE) {
            "STUN transactionId must be $TRANSACTION_ID_SIZE bytes"
        }
        val attrs = ArrayList<Pair<Int, ByteArray>>()
        if (username != null) {
            attrs.add(ATTR_USERNAME to username.encodeToByteArray())
        }
        if (priority != null) {
            attrs.add(ATTR_PRIORITY to uInt32Be(priority))
        }
        if (useCandidate) {
            attrs.add(ATTR_USE_CANDIDATE to ByteArray(0))
        }
        if (iceControlling != null) {
            attrs.add(ATTR_ICE_CONTROLLING to uInt64Be(iceControlling))
        }
        if (iceControlled != null) {
            attrs.add(ATTR_ICE_CONTROLLED to uInt64Be(iceControlled))
        }
        return encodeMessage(
            messageType = TYPE_BINDING_REQUEST,
            transactionId = transactionId,
            attributes = attrs,
            integrityKey = integrityKey,
            includeFingerprint = includeFingerprint
        )
    }

    fun buildBindingResponse(
        transactionId: ByteArray,
        xorMappedAddress: StunXorAddress,
        integrityKey: ByteArray? = null,
        includeFingerprint: Boolean = true
    ): ByteArray {
        require(transactionId.size == TRANSACTION_ID_SIZE) {
            "STUN transactionId must be $TRANSACTION_ID_SIZE bytes"
        }
        val attrs = ArrayList<Pair<Int, ByteArray>>()
        attrs.add(ATTR_XOR_MAPPED_ADDRESS to encodeXorMappedAddress(xorMappedAddress, transactionId))
        return encodeMessage(
            messageType = TYPE_BINDING_RESPONSE,
            transactionId = transactionId,
            attributes = attrs,
            integrityKey = integrityKey,
            includeFingerprint = includeFingerprint
        )
    }

    fun computeLongTermKey(username: String, realm: String, password: String): ByteArray =
        KNodeCrypto.createHash("md5")
            .update(KNodeBuffer.from("$username:$realm:$password".encodeToByteArray()))
            .digest()
            .toByteArray()

    fun buildAllocateRequest(
        transactionId: ByteArray = generateTransactionId(),
        requestedTransport: Int = TRANSPORT_UDP,
        username: String? = null,
        realm: String? = null,
        nonce: String? = null,
        integrityKey: ByteArray? = null,
        includeFingerprint: Boolean = false
    ): ByteArray {
        require(transactionId.size == TRANSACTION_ID_SIZE) {
            "STUN transactionId must be $TRANSACTION_ID_SIZE bytes"
        }
        val attrs = ArrayList<Pair<Int, ByteArray>>()
        attrs.add(ATTR_REQUESTED_TRANSPORT to byteArrayOf(requestedTransport.toByte(), 0, 0, 0))
        appendLongTermAuthAttrs(attrs, username, realm, nonce)
        return encodeMessage(
            messageType = TYPE_ALLOCATE_REQUEST,
            transactionId = transactionId,
            attributes = attrs,
            integrityKey = integrityKey,
            includeFingerprint = includeFingerprint
        )
    }

    fun buildAllocateResponse(
        transactionId: ByteArray,
        xorRelayedAddress: StunXorAddress,
        xorMappedAddress: StunXorAddress? = null,
        lifetimeSeconds: Long = 600L,
        integrityKey: ByteArray? = null,
        includeFingerprint: Boolean = false
    ): ByteArray {
        require(transactionId.size == TRANSACTION_ID_SIZE) {
            "STUN transactionId must be $TRANSACTION_ID_SIZE bytes"
        }
        val attrs = ArrayList<Pair<Int, ByteArray>>()
        attrs.add(ATTR_XOR_RELAYED_ADDRESS to encodeXorMappedAddress(xorRelayedAddress, transactionId))
        if (xorMappedAddress != null) {
            attrs.add(ATTR_XOR_MAPPED_ADDRESS to encodeXorMappedAddress(xorMappedAddress, transactionId))
        }
        attrs.add(ATTR_LIFETIME to uInt32Be(lifetimeSeconds))
        return encodeMessage(
            messageType = TYPE_ALLOCATE_RESPONSE,
            transactionId = transactionId,
            attributes = attrs,
            integrityKey = integrityKey,
            includeFingerprint = includeFingerprint
        )
    }

    fun buildTurnErrorResponse(
        messageType: Int,
        transactionId: ByteArray,
        errorCode: Int,
        reasonPhrase: String,
        realm: String? = null,
        nonce: String? = null,
        integrityKey: ByteArray? = null,
        includeFingerprint: Boolean = false
    ): ByteArray {
        require(transactionId.size == TRANSACTION_ID_SIZE) {
            "STUN transactionId must be $TRANSACTION_ID_SIZE bytes"
        }
        val reasonBytes = reasonPhrase.encodeToByteArray()
        val errPayload = ByteArray(4 + reasonBytes.size)
        errPayload[2] = ((errorCode / 100) and 0x07).toByte()
        errPayload[3] = (errorCode % 100).toByte()
        reasonBytes.copyInto(errPayload, 4)
        val attrs = ArrayList<Pair<Int, ByteArray>>()
        attrs.add(ATTR_ERROR_CODE to errPayload)
        if (realm != null) attrs.add(ATTR_REALM to realm.encodeToByteArray())
        if (nonce != null) attrs.add(ATTR_NONCE to nonce.encodeToByteArray())
        return encodeMessage(
            messageType = messageType,
            transactionId = transactionId,
            attributes = attrs,
            integrityKey = integrityKey,
            includeFingerprint = includeFingerprint
        )
    }

    fun buildCreatePermissionRequest(
        transactionId: ByteArray = generateTransactionId(),
        peerAddresses: List<StunXorAddress>,
        username: String? = null,
        realm: String? = null,
        nonce: String? = null,
        integrityKey: ByteArray? = null,
        includeFingerprint: Boolean = false
    ): ByteArray {
        require(transactionId.size == TRANSACTION_ID_SIZE) {
            "STUN transactionId must be $TRANSACTION_ID_SIZE bytes"
        }
        val attrs = ArrayList<Pair<Int, ByteArray>>()
        for (peer in peerAddresses) {
            attrs.add(ATTR_XOR_PEER_ADDRESS to encodeXorMappedAddress(peer, transactionId))
        }
        appendLongTermAuthAttrs(attrs, username, realm, nonce)
        return encodeMessage(
            messageType = TYPE_CREATE_PERMISSION_REQUEST,
            transactionId = transactionId,
            attributes = attrs,
            integrityKey = integrityKey,
            includeFingerprint = includeFingerprint
        )
    }

    fun buildCreatePermissionResponse(
        transactionId: ByteArray,
        integrityKey: ByteArray? = null,
        includeFingerprint: Boolean = false
    ): ByteArray {
        require(transactionId.size == TRANSACTION_ID_SIZE) {
            "STUN transactionId must be $TRANSACTION_ID_SIZE bytes"
        }
        return encodeMessage(
            messageType = TYPE_CREATE_PERMISSION_RESPONSE,
            transactionId = transactionId,
            attributes = emptyList(),
            integrityKey = integrityKey,
            includeFingerprint = includeFingerprint
        )
    }

    fun buildSendIndication(
        peerAddress: StunXorAddress,
        data: ByteArray,
        transactionId: ByteArray = generateTransactionId()
    ): ByteArray = buildTurnRelayIndication(
        messageType = TYPE_SEND_INDICATION,
        peerAddress = peerAddress,
        data = data,
        transactionId = transactionId
    )

    fun buildDataIndication(
        peerAddress: StunXorAddress,
        data: ByteArray,
        transactionId: ByteArray = generateTransactionId()
    ): ByteArray = buildTurnRelayIndication(
        messageType = TYPE_DATA_INDICATION,
        peerAddress = peerAddress,
        data = data,
        transactionId = transactionId
    )

    private fun buildTurnRelayIndication(
        messageType: Int,
        peerAddress: StunXorAddress,
        data: ByteArray,
        transactionId: ByteArray
    ): ByteArray {
        require(transactionId.size == TRANSACTION_ID_SIZE) {
            "STUN transactionId must be $TRANSACTION_ID_SIZE bytes"
        }
        return encodeMessage(
            messageType = messageType,
            transactionId = transactionId,
            attributes = listOf(
                ATTR_XOR_PEER_ADDRESS to encodeXorMappedAddress(peerAddress, transactionId),
                ATTR_DATA to data
            ),
            integrityKey = null,
            includeFingerprint = false
        )
    }

    private fun appendLongTermAuthAttrs(
        attrs: MutableList<Pair<Int, ByteArray>>,
        username: String?,
        realm: String?,
        nonce: String?
    ) {
        if (username != null) attrs.add(ATTR_USERNAME to username.encodeToByteArray())
        if (realm != null) attrs.add(ATTR_REALM to realm.encodeToByteArray())
        if (nonce != null) attrs.add(ATTR_NONCE to nonce.encodeToByteArray())
    }

    fun buildBindingErrorResponse(
        transactionId: ByteArray,
        errorCode: Int,
        reasonPhrase: String,
        integrityKey: ByteArray? = null,
        includeFingerprint: Boolean = true
    ): ByteArray {
        require(transactionId.size == TRANSACTION_ID_SIZE) {
            "STUN transactionId must be $TRANSACTION_ID_SIZE bytes"
        }
        val reasonBytes = reasonPhrase.encodeToByteArray()
        val errPayload = ByteArray(4 + reasonBytes.size)
        errPayload[2] = ((errorCode / 100) and 0x07).toByte()
        errPayload[3] = (errorCode % 100).toByte()
        reasonBytes.copyInto(errPayload, 4)
        return encodeMessage(
            messageType = TYPE_BINDING_ERROR_RESPONSE,
            transactionId = transactionId,
            attributes = listOf(ATTR_ERROR_CODE to errPayload),
            integrityKey = integrityKey,
            includeFingerprint = includeFingerprint
        )
    }

    fun parse(data: ByteArray, integrityKey: ByteArray? = null): StunMessage? {
        if (!isStunPacket(data)) return null
        val messageType = readUInt16Be(data, 0)
        val bodyLen = readUInt16Be(data, 2)
        if ((bodyLen and 0x03) != 0 || HEADER_SIZE + bodyLen > data.size) return null
        val txId = data.copyOfRange(8, 20)

        var username: String? = null
        var xorMapped: StunXorAddress? = null
        var mapped: StunXorAddress? = null
        var xorRelayed: StunXorAddress? = null
        val xorPeers = ArrayList<StunXorAddress>()
        var realm: String? = null
        var nonce: String? = null
        var lifetimeSeconds: Long? = null
        var requestedTransport: Int? = null
        var turnData: ByteArray? = null
        var priority: Long? = null
        var useCandidate = false
        var iceControlling: ULong? = null
        var iceControlled: ULong? = null
        var errorCode: Int? = null
        var errorReason: String? = null
        var hasMessageIntegrity = false
        var integrityValid: Boolean? = null
        var hasFingerprint = false
        var fingerprintValid: Boolean? = null

        var pos = HEADER_SIZE
        val end = HEADER_SIZE + bodyLen
        while (pos + 4 <= end) {
            val attrType = readUInt16Be(data, pos)
            val attrLen = readUInt16Be(data, pos + 2)
            val valStart = pos + 4
            val valEnd = valStart + attrLen
            if (valEnd > end) return null
            val paddedLen = (attrLen + 3) and 0xFFFC
            val nextPos = valStart + paddedLen

            when (attrType) {
                ATTR_MAPPED_ADDRESS -> {
                    mapped = decodeMappedAddress(data, valStart, attrLen, xorWithTx = false, txId = txId)
                }
                ATTR_XOR_MAPPED_ADDRESS -> {
                    xorMapped = decodeMappedAddress(data, valStart, attrLen, xorWithTx = true, txId = txId)
                }
                ATTR_XOR_RELAYED_ADDRESS -> {
                    xorRelayed = decodeMappedAddress(data, valStart, attrLen, xorWithTx = true, txId = txId)
                }
                ATTR_XOR_PEER_ADDRESS -> {
                    decodeMappedAddress(data, valStart, attrLen, xorWithTx = true, txId = txId)?.let {
                        xorPeers.add(it)
                    }
                }
                ATTR_USERNAME -> {
                    username = data.copyOfRange(valStart, valEnd).decodeToString()
                }
                ATTR_REALM -> {
                    realm = data.copyOfRange(valStart, valEnd).decodeToString()
                }
                ATTR_NONCE -> {
                    nonce = data.copyOfRange(valStart, valEnd).decodeToString()
                }
                ATTR_LIFETIME -> if (attrLen >= 4) {
                    lifetimeSeconds = readUInt32Be(data, valStart)
                }
                ATTR_REQUESTED_TRANSPORT -> if (attrLen >= 1) {
                    requestedTransport = data[valStart].toInt() and 0xFF
                }
                ATTR_DATA -> {
                    turnData = data.copyOfRange(valStart, valEnd)
                }
                ATTR_PRIORITY -> if (attrLen >= 4) {
                    priority = readUInt32Be(data, valStart)
                }
                ATTR_USE_CANDIDATE -> {
                    useCandidate = true
                }
                ATTR_ICE_CONTROLLING -> if (attrLen >= 8) {
                    iceControlling = readUInt64Be(data, valStart)
                }
                ATTR_ICE_CONTROLLED -> if (attrLen >= 8) {
                    iceControlled = readUInt64Be(data, valStart)
                }
                ATTR_ERROR_CODE -> if (attrLen >= 4) {
                    val cls = data[valStart + 2].toInt() and 0x07
                    val num = data[valStart + 3].toInt() and 0xFF
                    errorCode = cls * 100 + num
                    errorReason = if (attrLen > 4) data.copyOfRange(valStart + 4, valEnd).decodeToString() else ""
                }
                ATTR_MESSAGE_INTEGRITY -> if (attrLen == 20) {
                    hasMessageIntegrity = true
                    if (integrityKey != null) {
                        val expectedHmac = computeMessageIntegrity(data, attrHeaderOffset = pos, key = integrityKey)
                        val actualHmac = data.copyOfRange(valStart, valEnd)
                        integrityValid = constantTimeEquals(expectedHmac, actualHmac)
                    }
                }
                ATTR_FINGERPRINT -> if (attrLen == 4) {
                    hasFingerprint = true
                    val actualFp = readUInt32Be(data, valStart).toInt()
                    val expectedFp = computeFingerprint(data, attrHeaderOffset = pos)
                    fingerprintValid = (actualFp == expectedFp)
                }
            }
            if (nextPos <= pos) break
            pos = nextPos
        }

        return StunMessage(
            messageType = messageType,
            transactionId = txId,
            username = username,
            xorMappedAddress = xorMapped,
            mappedAddress = mapped,
            xorRelayedAddress = xorRelayed,
            xorPeerAddress = xorPeers.firstOrNull(),
            xorPeerAddresses = xorPeers,
            realm = realm,
            nonce = nonce,
            lifetimeSeconds = lifetimeSeconds,
            requestedTransport = requestedTransport,
            data = turnData,
            priority = priority,
            useCandidate = useCandidate,
            iceControlling = iceControlling,
            iceControlled = iceControlled,
            errorCode = errorCode,
            errorReason = errorReason,
            hasMessageIntegrity = hasMessageIntegrity,
            messageIntegrityValid = integrityValid,
            hasFingerprint = hasFingerprint,
            fingerprintValid = fingerprintValid
        )
    }

    fun crc32(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        var crc = 0xFFFFFFFF.toInt()
        for (i in offset until offset + length) {
            val idx = (crc xor (data[i].toInt() and 0xFF)) and 0xFF
            crc = (crc ushr 8) xor CRC32_TABLE[idx]
        }
        return crc.inv()
    }

    private fun encodeMessage(
        messageType: Int,
        transactionId: ByteArray,
        attributes: List<Pair<Int, ByteArray>>,
        integrityKey: ByteArray?,
        includeFingerprint: Boolean
    ): ByteArray {
        var attrBytesLen = 0
        for ((_, value) in attributes) {
            attrBytesLen += 4 + ((value.size + 3) and 0xFFFC)
        }
        val miAttrOffset = HEADER_SIZE + attrBytesLen
        val miSize = if (integrityKey != null) 24 else 0
        val fpAttrOffset = miAttrOffset + miSize
        val fpSize = if (includeFingerprint) 8 else 0
        val totalLen = HEADER_SIZE + attrBytesLen + miSize + fpSize
        val out = ByteArray(totalLen)

        writeUInt16Be(out, 0, messageType)
        MAGIC_BYTES.copyInto(out, 4)
        transactionId.copyInto(out, 8)

        var pos = HEADER_SIZE
        for ((type, value) in attributes) {
            writeUInt16Be(out, pos, type)
            writeUInt16Be(out, pos + 2, value.size)
            value.copyInto(out, pos + 4)
            pos += 4 + ((value.size + 3) and 0xFFFC)
        }

        if (integrityKey != null) {
            // Length field for MESSAGE-INTEGRITY includes up through the 24-byte MESSAGE-INTEGRITY attribute.
            writeUInt16Be(out, 2, (miAttrOffset - HEADER_SIZE) + 24)
            val hmac = computeMessageIntegrity(out, attrHeaderOffset = miAttrOffset, key = integrityKey)
            writeUInt16Be(out, miAttrOffset, ATTR_MESSAGE_INTEGRITY)
            writeUInt16Be(out, miAttrOffset + 2, 20)
            hmac.copyInto(out, miAttrOffset + 4)
        }

        if (includeFingerprint) {
            writeUInt16Be(out, 2, (fpAttrOffset - HEADER_SIZE) + 8)
            val fp = computeFingerprint(out, attrHeaderOffset = fpAttrOffset)
            writeUInt16Be(out, fpAttrOffset, ATTR_FINGERPRINT)
            writeUInt16Be(out, fpAttrOffset + 2, 4)
            writeUInt32Be(out, fpAttrOffset + 4, fp.toLong() and 0xFFFFFFFFL)
        } else {
            writeUInt16Be(out, 2, totalLen - HEADER_SIZE)
        }

        return out
    }

    private fun computeMessageIntegrity(packet: ByteArray, attrHeaderOffset: Int, key: ByteArray): ByteArray {
        val snapshot = packet.copyOfRange(0, attrHeaderOffset)
        val adjustedBodyLen = (attrHeaderOffset - HEADER_SIZE) + 24
        writeUInt16Be(snapshot, 2, adjustedBodyLen)
        return KNodeCrypto.createHmac("sha1", KNodeBuffer.from(key))
            .update(KNodeBuffer.from(snapshot))
            .digest()
            .toByteArray()
    }

    private fun computeFingerprint(packet: ByteArray, attrHeaderOffset: Int): Int {
        val snapshot = packet.copyOfRange(0, attrHeaderOffset)
        val adjustedBodyLen = (attrHeaderOffset - HEADER_SIZE) + 8
        writeUInt16Be(snapshot, 2, adjustedBodyLen)
        return crc32(snapshot) xor FINGERPRINT_XOR
    }

    private fun encodeXorMappedAddress(addr: StunXorAddress, txId: ByteArray): ByteArray {
        val ipBytes = parseIpv4OrIpv6(addr.address)
            ?: throw IllegalArgumentException("Invalid IP address '${addr.address}' for STUN XOR-MAPPED-ADDRESS")
        val family = if (ipBytes.size == 4) 1 else 2
        val out = ByteArray(4 + ipBytes.size)
        out[0] = 0
        out[1] = family.toByte()
        val xPort = addr.port xor ((MAGIC_COOKIE ushr 16) and 0xFFFF)
        writeUInt16Be(out, 2, xPort)
        for (i in ipBytes.indices) {
            val mask = if (i < 4) MAGIC_BYTES[i] else txId[i - 4]
            out[4 + i] = (ipBytes[i].toInt() xor mask.toInt()).toByte()
        }
        return out
    }

    private fun decodeMappedAddress(
        data: ByteArray,
        offset: Int,
        length: Int,
        xorWithTx: Boolean,
        txId: ByteArray
    ): StunXorAddress? {
        if (length < 8) return null
        val family = data[offset + 1].toInt() and 0xFF
        val rawPort = readUInt16Be(data, offset + 2)
        val port = if (xorWithTx) rawPort xor ((MAGIC_COOKIE ushr 16) and 0xFFFF) else rawPort
        return when (family) {
            1 -> {
                if (length < 8) return null
                val ip = ByteArray(4) { i ->
                    val b = data[offset + 4 + i].toInt() and 0xFF
                    if (xorWithTx) (b xor (MAGIC_BYTES[i].toInt() and 0xFF)).toByte() else b.toByte()
                }
                val ipStr = ip.joinToString(".") { (it.toInt() and 0xFF).toString() }
                StunXorAddress(ipStr, port, family = 1)
            }
            2 -> {
                if (length < 20) return null
                val ip = ByteArray(16) { i ->
                    val b = data[offset + 4 + i].toInt() and 0xFF
                    if (xorWithTx) {
                        val mask = if (i < 4) MAGIC_BYTES[i].toInt() and 0xFF else txId[i - 4].toInt() and 0xFF
                        (b xor mask).toByte()
                    } else {
                        b.toByte()
                    }
                }
                val groups = List(8) { idx ->
                    val hi = ip[idx * 2].toInt() and 0xFF
                    val lo = ip[idx * 2 + 1].toInt() and 0xFF
                    ((hi shl 8) or lo).toString(16)
                }
                StunXorAddress(groups.joinToString(":"), port, family = 2)
            }
            else -> null
        }
    }

    private fun parseIpv4OrIpv6(ip: String): ByteArray? {
        val trimmed = ip.trim()
        val parts = trimmed.split('.')
        if (parts.size == 4) {
            val out = ByteArray(4)
            for (i in 0 until 4) {
                val n = parts[i].toIntOrNull() ?: return null
                if (n !in 0..255) return null
                out[i] = n.toByte()
            }
            return out
        }
        if (trimmed == "::1") {
            return ByteArray(16).apply { this[15] = 1 }
        }
        return null
    }

    private fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or ((a[i].toInt() xor b[i].toInt()) and 0xFF)
        }
        return diff == 0
    }

    private fun uInt32Be(v: Long): ByteArray = ByteArray(4).also { writeUInt32Be(it, 0, v) }

    private fun uInt64Be(v: ULong): ByteArray = ByteArray(8) { i ->
        ((v shr ((7 - i) * 8)) and 0xFFUL).toByte()
    }

    private fun readUInt16Be(buf: ByteArray, off: Int): Int =
        ((buf[off].toInt() and 0xFF) shl 8) or (buf[off + 1].toInt() and 0xFF)

    private fun writeUInt16Be(buf: ByteArray, off: Int, value: Int) {
        buf[off] = ((value ushr 8) and 0xFF).toByte()
        buf[off + 1] = (value and 0xFF).toByte()
    }

    private fun readUInt32Be(buf: ByteArray, off: Int): Long =
        ((buf[off].toLong() and 0xFFL) shl 24) or
            ((buf[off + 1].toLong() and 0xFFL) shl 16) or
            ((buf[off + 2].toLong() and 0xFFL) shl 8) or
            (buf[off + 3].toLong() and 0xFFL)

    private fun writeUInt32Be(buf: ByteArray, off: Int, value: Long) {
        buf[off] = ((value ushr 24) and 0xFFL).toByte()
        buf[off + 1] = ((value ushr 16) and 0xFFL).toByte()
        buf[off + 2] = ((value ushr 8) and 0xFFL).toByte()
        buf[off + 3] = (value and 0xFFL).toByte()
    }

    private fun readUInt64Be(buf: ByteArray, off: Int): ULong {
        var acc = 0UL
        for (i in 0 until 8) {
            acc = (acc shl 8) or (buf[off + i].toULong() and 0xFFUL)
        }
        return acc
    }
}
