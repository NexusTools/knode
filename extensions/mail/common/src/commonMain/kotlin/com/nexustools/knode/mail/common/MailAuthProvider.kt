package com.nexustools.knode.mail.common

/**
 * Shared async server-side authentication SPI for SMTP, IMAP, and POP3 servers.
 */
interface MailAuthProvider {
    suspend fun authenticatePlain(username: String, password: String): Boolean
    suspend fun getPasswordForChallenge(username: String): String? = null
    suspend fun authenticateOAuth2(username: String, accessToken: String): Boolean = false

    companion object {
        fun inMemory(
            users: Map<String, String>,
            oauthTokens: Map<String, String> = emptyMap()
        ): MailAuthProvider = object : MailAuthProvider {
            override suspend fun authenticatePlain(username: String, password: String): Boolean =
                users[username] == password

            override suspend fun getPasswordForChallenge(username: String): String? =
                users[username]

            override suspend fun authenticateOAuth2(username: String, accessToken: String): Boolean =
                oauthTokens[username] == accessToken
        }
    }
}
