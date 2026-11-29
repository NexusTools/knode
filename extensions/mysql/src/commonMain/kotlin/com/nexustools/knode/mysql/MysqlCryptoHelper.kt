package com.nexustools.knode.mysql

/**
 * Cross-platform cryptographic primitive facade for MySQL authentication plugins.
 */
internal expect object MysqlCryptoHelper {
    fun sha1(data: ByteArray): ByteArray
    fun sha256(data: ByteArray): ByteArray
    fun randomBytes(size: Int): ByteArray
}
