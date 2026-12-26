package com.nexustools.knode.aitooling.engine

import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serializes concurrent AI prompt requests against a mutable [BaseAIProvider] using a coroutine [Mutex].
 */
class EngineQueue(
    private var provider: BaseAIProvider
) {
    private val mutex = Mutex()

    fun setProvider(provider: BaseAIProvider) {
        this.provider = provider
    }

    suspend fun prompt(
        history: List<ChatHistoryItem>,
        promptText: String
    ): String = mutex.withLock {
        provider.prompt(history, promptText).text
    }
}
