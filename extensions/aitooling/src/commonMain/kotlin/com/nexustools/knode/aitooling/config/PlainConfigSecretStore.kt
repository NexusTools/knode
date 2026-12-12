package com.nexustools.knode.aitooling.config

/**
 * Sentinel [AiSecretStore] indicating secrets should remain stored inline inside the config JSON.
 */
class PlainConfigSecretStore : AiSecretStore {
    override suspend fun get(account: String): String? = null
    override suspend fun set(account: String, secret: String) {}
    override suspend fun delete(account: String) {}
}
