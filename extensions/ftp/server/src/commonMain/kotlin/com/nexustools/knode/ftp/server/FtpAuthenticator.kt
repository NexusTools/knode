package com.nexustools.knode.ftp.server

/**
 * Pluggable asynchronous authenticator for [FtpServer].
 */
fun interface FtpAuthenticator {
    suspend fun authenticate(username: String, password: String, remoteAddress: String?): FtpAuthResult
}
