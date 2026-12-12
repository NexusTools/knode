package com.nexustools.knode.webrtc

/**
 * Parsed RFC 5389 / RFC 8445 STUN message.
 */
data class StunMessage(
    val messageType: Int,
    val transactionId: ByteArray,
    val username: String? = null,
    val xorMappedAddress: StunXorAddress? = null,
    val mappedAddress: StunXorAddress? = null,
    val priority: Long? = null,
    val useCandidate: Boolean = false,
    val iceControlling: ULong? = null,
    val iceControlled: ULong? = null,
    val errorCode: Int? = null,
    val errorReason: String? = null,
    val hasMessageIntegrity: Boolean = false,
    val messageIntegrityValid: Boolean? = null,
    val hasFingerprint: Boolean = false,
    val fingerprintValid: Boolean? = null
) {
    val isRequest: Boolean get() = (messageType and 0x0110) == 0x0000
    val isSuccessResponse: Boolean get() = (messageType and 0x0110) == 0x0100
    val isErrorResponse: Boolean get() = (messageType and 0x0110) == 0x0110

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StunMessage) return false
        return messageType == other.messageType &&
            transactionId.contentEquals(other.transactionId) &&
            username == other.username &&
            xorMappedAddress == other.xorMappedAddress &&
            mappedAddress == other.mappedAddress &&
            priority == other.priority &&
            useCandidate == other.useCandidate &&
            iceControlling == other.iceControlling &&
            iceControlled == other.iceControlled &&
            errorCode == other.errorCode &&
            errorReason == other.errorReason &&
            hasMessageIntegrity == other.hasMessageIntegrity &&
            messageIntegrityValid == other.messageIntegrityValid &&
            hasFingerprint == other.hasFingerprint &&
            fingerprintValid == other.fingerprintValid
    }

    override fun hashCode(): Int {
        var result = messageType
        result = 31 * result + transactionId.contentHashCode()
        result = 31 * result + (username?.hashCode() ?: 0)
        result = 31 * result + (xorMappedAddress?.hashCode() ?: 0)
        return result
    }
}
