package com.nexustools.knode.websockets.common

/**
 * RFC 6455 section 7.4 WebSocket close status codes and validation helpers.
 */
enum class WsCloseCode(val code: Int, val defaultReason: String) {
    NORMAL_CLOSURE(1000, "Normal Closure"),
    GOING_AWAY(1001, "Going Away"),
    PROTOCOL_ERROR(1002, "Protocol Error"),
    UNSUPPORTED_DATA(1003, "Unsupported Data"),
    NO_STATUS_RECEIVED(1005, "No Status Received"),
    ABNORMAL_CLOSURE(1006, "Abnormal Closure"),
    INVALID_FRAME_PAYLOAD_DATA(1007, "Invalid Frame Payload Data"),
    POLICY_VIOLATION(1008, "Policy Violation"),
    MESSAGE_TOO_BIG(1009, "Message Too Big"),
    MANDATORY_EXTENSION(1010, "Mandatory Extension"),
    INTERNAL_ERROR(1011, "Internal Server Error"),
    SERVICE_RESTART(1012, "Service Restart"),
    TRY_AGAIN_LATER(1013, "Try Again Later"),
    BAD_GATEWAY(1014, "Bad Gateway"),
    TLS_HANDSHAKE(1015, "TLS Handshake Failure");

    companion object {
        fun fromCode(code: Int): WsCloseCode? =
            entries.firstOrNull { it.code == code }

        /**
         * Returns true if [code] is legal to transmit in an RFC 6455 CLOSE frame on the wire.
         * Codes 1004, 1005, 1006, 1015 and ranges below 1000 or >= 5000 are forbidden on the wire.
         */
        fun isValidWireCode(code: Int): Boolean = when (code) {
            in 1000..1003 -> true
            in 1007..1014 -> true
            in 3000..4999 -> true
            else -> false
        }

        /**
         * Returns true if an application is permitted to pass [code] to `close(code, reason)`.
         * RFC 6455 / WHATWG restricts client/server application sends to 1000 or 3000..4999
         * (with standard protocol codes 1001..1014 allowed for internal server/protocol teardown).
         */
        fun isValidSendCode(code: Int): Boolean = isValidWireCode(code)
    }
}
