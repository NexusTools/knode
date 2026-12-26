package com.nexustools.knode.aitooling.config

/**
 * Persistence backend abstraction for reading and writing serialized AI configuration text.
 */
interface AiConfigStorage {
    suspend fun readText(): String?
    suspend fun writeText(content: String)
}
