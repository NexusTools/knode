package com.nexustools.knode.mysql

import com.nexustools.knode.model.KNodeTlsConnectOptions

/**
 * Configuration options for [MysqlConnection] and [MysqlPool].
 */
data class MysqlConnectOptions(
    val host: String = "127.0.0.1",
    val port: Int = 3306,
    val user: String = "root",
    val password: String = "",
    val database: String? = null,
    val security: MysqlSecurityMode = MysqlSecurityMode.PREFERRED,
    val tlsOptions: KNodeTlsConnectOptions = KNodeTlsConnectOptions(),
    val charset: MysqlCharset = MysqlCharset.UTF8MB4_0900_AI_CI,
    val connectTimeoutMs: Long = 10_000L,
    val queryTimeoutMs: Long = 30_000L,
    val multiStatements: Boolean = false,
    val foundRows: Boolean = false,
    val compress: Boolean = false,
    val allowPublicKeyRetrieval: Boolean = true,
    val serverRsaPublicKeyPem: String? = null,
    val connectAttributes: Map<String, String> = emptyMap(),
    val maxConnections: Int = 10,
    val minIdle: Int = 0,
    val queueLimit: Int = 1000,
    val acquireTimeoutMs: Long = 10_000L,
    val idleTimeoutMs: Long = 60_000L,
    val testOnBorrow: Boolean = false
)
