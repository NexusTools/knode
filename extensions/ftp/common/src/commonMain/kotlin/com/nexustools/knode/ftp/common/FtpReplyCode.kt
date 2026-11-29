package com.nexustools.knode.ftp.common

/**
 * Standard RFC 959, RFC 2228, RFC 2428, RFC 3659, and RFC 4217 3-digit FTP reply codes.
 */
enum class FtpReplyCode(val code: Int, val defaultMessage: String) {
    RESTART_MARKER(110, "Restart marker reply"),
    SERVICE_READY_IN_MINUTES(120, "Service ready in nnn minutes"),
    DATA_CONNECTION_ALREADY_OPEN(125, "Data connection already open; transfer starting"),
    FILE_STATUS_OK_OPENING_DATA(150, "File status okay; about to open data connection"),

    COMMAND_OK(200, "Command okay"),
    COMMAND_NOT_IMPLEMENTED_SUPERFLUOUS(202, "Command not implemented, superfluous at this site"),
    SYSTEM_STATUS(211, "System status, or system help reply"),
    DIRECTORY_STATUS(212, "Directory status"),
    FILE_STATUS(213, "File status"),
    HELP_MESSAGE(214, "Help message"),
    NAME_SYSTEM_TYPE(215, "UNIX Type: L8"),
    SERVICE_READY(220, "Service ready for new user"),
    SERVICE_CLOSING_CONTROL(221, "Service closing control connection"),
    DATA_CONNECTION_OPEN_NO_TRANSFER(225, "Data connection open; no transfer in progress"),
    CLOSING_DATA_CONNECTION(226, "Closing data connection; requested file action successful"),
    ENTERING_PASSIVE_MODE(227, "Entering Passive Mode"),
    ENTERING_LONG_PASSIVE_MODE(228, "Entering Long Passive Mode"),
    ENTERING_EXTENDED_PASSIVE_MODE(229, "Entering Extended Passive Mode"),
    USER_LOGGED_IN(230, "User logged in, proceed"),
    AUTH_OK(234, "AUTH command ok; starting TLS negotiation"),
    REQUESTED_FILE_ACTION_OK(250, "Requested file action okay, completed"),
    PATHNAME_CREATED(257, "PATHNAME created"),

    USER_NAME_OK_NEED_PASSWORD(331, "User name okay, need password"),
    NEED_ACCOUNT_FOR_LOGIN(332, "Need account for login"),
    REQUESTED_FILE_ACTION_PENDING_INFO(350, "Requested file action pending further information"),

    SERVICE_NOT_AVAILABLE(421, "Service not available, closing control connection"),
    CANNOT_OPEN_DATA_CONNECTION(425, "Can't open data connection"),
    CONNECTION_CLOSED_TRANSFER_ABORTED(426, "Connection closed; transfer aborted"),
    REQUESTED_FILE_ACTION_NOT_TAKEN(450, "Requested file action not taken"),
    REQUESTED_ACTION_ABORTED_LOCAL_ERROR(451, "Requested action aborted: local error in processing"),
    REQUESTED_ACTION_NOT_TAKEN_INSUFFICIENT_STORAGE(452, "Requested action not taken: insufficient storage"),

    SYNTAX_ERROR_COMMAND(500, "Syntax error, command unrecognized"),
    SYNTAX_ERROR_PARAMETER(501, "Syntax error in parameters or arguments"),
    COMMAND_NOT_IMPLEMENTED(502, "Command not implemented"),
    BAD_SEQUENCE_OF_COMMANDS(503, "Bad sequence of commands"),
    COMMAND_NOT_IMPLEMENTED_FOR_PARAMETER(504, "Command not implemented for that parameter"),
    NOT_LOGGED_IN(530, "Not logged in"),
    NEED_ACCOUNT_FOR_STORING(532, "Need account for storing files"),
    PROTECTION_LEVEL_DENIED(534, "Request denied for policy reasons"),
    REQUEST_DENIED_POLICY(535, "Failed security check"),
    REQUESTED_PROT_LEVEL_NOT_SUPPORTED(536, "Requested PROT level not supported by mechanism"),
    ACTION_NOT_TAKEN_FILE_UNAVAILABLE(550, "Requested action not taken. File unavailable"),
    ACTION_ABORTED_PAGE_TYPE_UNKNOWN(551, "Requested action aborted: page type unknown"),
    FILE_ACTION_ABORTED_EXCEEDED_STORAGE(552, "Requested file action aborted. Exceeded storage allocation"),
    ACTION_NOT_TAKEN_FILENAME_NOT_ALLOWED(553, "Requested action not taken. File name not allowed");

    enum class ReplyClass {
        PRELIMINARY,
        COMPLETION,
        INTERMEDIATE,
        TRANSIENT_NEGATIVE,
        PERMANENT_NEGATIVE
    }

    val replyClass: ReplyClass
        get() = classify(code)

    companion object {
        private val byCode: Map<Int, FtpReplyCode> = entries.associateBy { it.code }

        fun fromCode(code: Int): FtpReplyCode? = byCode[code]

        fun classify(code: Int): ReplyClass = when (code / 100) {
            1 -> ReplyClass.PRELIMINARY
            2 -> ReplyClass.COMPLETION
            3 -> ReplyClass.INTERMEDIATE
            4 -> ReplyClass.TRANSIENT_NEGATIVE
            else -> ReplyClass.PERMANENT_NEGATIVE
        }
    }
}
