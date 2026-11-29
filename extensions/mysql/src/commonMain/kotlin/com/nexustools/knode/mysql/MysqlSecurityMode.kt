package com.nexustools.knode.mysql

/**
 * TLS transport verification mode for MySQL client connections.
 */
enum class MysqlSecurityMode {
    /** Do not negotiate TLS (`SSLRequest`). */
    DISABLED,

    /** Upgrade to TLS if the server advertises `CLIENT_SSL`, otherwise stay plaintext. */
    PREFERRED,

    /** Require TLS encryption; certificate chain validation follows [MysqlConnectOptions.tlsOptions]. */
    REQUIRED,

    /** Require TLS and validate server certificate against configured CA certificates. */
    VERIFY_CA,

    /** Require TLS, validate CA certificates, and verify peer hostname matches SAN/CN. */
    VERIFY_IDENTITY
}
