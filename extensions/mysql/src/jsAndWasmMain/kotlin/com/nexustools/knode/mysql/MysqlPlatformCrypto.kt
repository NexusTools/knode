package com.nexustools.knode.mysql

internal expect fun mysqlPlatformCryptoRandomBytes(size: Int): ByteArray

internal expect fun mysqlPlatformNodeDigest(algorithm: String, data: ByteArray): ByteArray
