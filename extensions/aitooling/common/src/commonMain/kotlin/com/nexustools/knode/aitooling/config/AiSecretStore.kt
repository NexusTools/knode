package com.nexustools.knode.aitooling.config

/**
 * Secret storage abstraction for API keys and OAuth tokens marked `secret = true` in the settings schema.
 */
interface AiSecretStore {
    suspend fun get(account: String): String?
    suspend fun set(account: String, secret: String)
    suspend fun delete(account: String)
}
