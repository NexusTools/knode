package com.nexustools.knode.mysql

/**
 * MySQL Client/Server protocol capability flags and status bitmasks.
 */
object MysqlCapabilities {
    const val CLIENT_LONG_PASSWORD = 0x00000001
    const val CLIENT_FOUND_ROWS = 0x00000002
    const val CLIENT_LONG_FLAG = 0x00000004
    const val CLIENT_CONNECT_WITH_DB = 0x00000008
    const val CLIENT_NO_SCHEMA = 0x00000010
    const val CLIENT_COMPRESS = 0x00000020
    const val CLIENT_ODBC = 0x00000040
    const val CLIENT_LOCAL_FILES = 0x00000080
    const val CLIENT_IGNORE_SPACE = 0x00000100
    const val CLIENT_PROTOCOL_41 = 0x00000200
    const val CLIENT_INTERACTIVE = 0x00000400
    const val CLIENT_SSL = 0x00000800
    const val CLIENT_IGNORE_SIGPIPE = 0x00001000
    const val CLIENT_TRANSACTIONS = 0x00002000
    const val CLIENT_RESERVED = 0x00004000
    const val CLIENT_SECURE_CONNECTION = 0x00008000
    const val CLIENT_MULTI_STATEMENTS = 0x00010000
    const val CLIENT_MULTI_RESULTS = 0x00020000
    const val CLIENT_PS_MULTI_RESULTS = 0x00040000
    const val CLIENT_PLUGIN_AUTH = 0x00080000
    const val CLIENT_CONNECT_ATTRS = 0x00100000
    const val CLIENT_PLUGIN_AUTH_LENENC_CLIENT_DATA = 0x00200000
    const val CLIENT_CAN_HANDLE_EXPIRED_PASSWORDS = 0x00400000
    const val CLIENT_SESSION_TRACK = 0x00800000
    const val CLIENT_DEPRECATE_EOF = 0x01000000
    const val CLIENT_ZSTD_COMPRESSION_ALGORITHM = 0x04000000

    const val SERVER_STATUS_IN_TRANS = 0x0001
    const val SERVER_STATUS_AUTOCOMMIT = 0x0002
    const val SERVER_MORE_RESULTS_EXISTS = 0x0008
    const val SERVER_STATUS_NO_GOOD_INDEX_USED = 0x0010
    const val SERVER_STATUS_NO_INDEX_USED = 0x0020
    const val SERVER_STATUS_CURSOR_EXISTS = 0x0040
    const val SERVER_STATUS_LAST_ROW_SENT = 0x0080
    const val SERVER_STATUS_DB_DROPPED = 0x0100
    const val SERVER_STATUS_NO_BACKSLASH_ESCAPES = 0x0200
    const val SERVER_STATUS_METADATA_CHANGED = 0x0400
    const val SERVER_QUERY_WAS_SLOW = 0x0800
    const val SERVER_PS_OUT_PARAMS = 0x1000
    const val SERVER_STATUS_IN_TRANS_READONLY = 0x2000
    const val SERVER_SESSION_STATE_CHANGED = 0x4000

    fun hasFlag(capabilities: Int, flag: Int): Boolean = (capabilities and flag) == flag

    fun computeClientFlags(
        serverCapabilities: Int,
        options: MysqlConnectOptions,
        useSsl: Boolean
    ): Int {
        var flags = CLIENT_LONG_PASSWORD or
            CLIENT_LONG_FLAG or
            CLIENT_PROTOCOL_41 or
            CLIENT_TRANSACTIONS or
            CLIENT_SECURE_CONNECTION or
            CLIENT_MULTI_RESULTS or
            CLIENT_PS_MULTI_RESULTS or
            CLIENT_PLUGIN_AUTH or
            CLIENT_PLUGIN_AUTH_LENENC_CLIENT_DATA or
            CLIENT_DEPRECATE_EOF or
            CLIENT_SESSION_TRACK or
            CLIENT_CONNECT_ATTRS

        if (options.foundRows) flags = flags or CLIENT_FOUND_ROWS
        if (!options.database.isNullOrEmpty()) flags = flags or CLIENT_CONNECT_WITH_DB
        if (options.multiStatements) flags = flags or CLIENT_MULTI_STATEMENTS
        if (options.compress && hasFlag(serverCapabilities, CLIENT_COMPRESS)) flags = flags or CLIENT_COMPRESS
        if (useSsl) flags = flags or CLIENT_SSL
        return flags and (serverCapabilities or CLIENT_SSL or CLIENT_CONNECT_WITH_DB or CLIENT_PROTOCOL_41 or CLIENT_LONG_PASSWORD or CLIENT_TRANSACTIONS or CLIENT_SECURE_CONNECTION)
    }
}
