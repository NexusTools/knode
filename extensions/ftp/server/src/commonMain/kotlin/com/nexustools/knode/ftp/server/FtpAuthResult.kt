package com.nexustools.knode.ftp.server

/**
 * Authentication outcome returned by [FtpAuthenticator].
 */
data class FtpAuthResult(
    val authenticated: Boolean,
    val principal: String? = null,
    val homeDirectory: String = "/",
    val readOnly: Boolean = false,
    val permissions: Set<String> = emptySet(),
    val rejectionMessage: String? = null,
    val filesystem: FtpFilesystem? = null
) {
    companion object {
        fun success(
            principal: String,
            homeDirectory: String = "/",
            readOnly: Boolean = false,
            permissions: Set<String> = emptySet(),
            filesystem: FtpFilesystem? = null
        ): FtpAuthResult = FtpAuthResult(
            authenticated = true,
            principal = principal,
            homeDirectory = homeDirectory,
            readOnly = readOnly,
            permissions = permissions,
            filesystem = filesystem
        )

        fun failure(message: String = "Login incorrect"): FtpAuthResult = FtpAuthResult(
            authenticated = false,
            rejectionMessage = message
        )
    }
}
