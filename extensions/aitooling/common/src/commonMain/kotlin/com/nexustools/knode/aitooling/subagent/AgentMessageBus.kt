package com.nexustools.knode.aitooling.subagent

import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Reactive async message bus delivering [AgentMessage]s between coordinator and subagent
 * conversations, triggering immediate coroutine wakeup callbacks without polling loops.
 */
class AgentMessageBus(
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default)
) {
    private val lock = KNodePlatformLock()
    private val mailboxes = LinkedHashMap<String, Channel<AgentMessage>>()
    private val subscribers = LinkedHashMap<String, MutableList<suspend (AgentMessage) -> Unit>>()
    private val history = mutableListOf<AgentMessage>()
    private var messageSeq: Long = 0L

    fun subscribe(
        recipientId: String,
        handler: suspend (AgentMessage) -> Unit
    ): () -> Unit {
        val cleanId = recipientId.trim()
        if (cleanId.isEmpty()) {
            throw KNodeException(
                message = "AgentMessageBus subscribe requires non-blank recipientId.",
                code = "ERR_INVALID_AGENT_MESSAGE"
            )
        }
        lock.withLock {
            subscribers.getOrPut(cleanId) { mutableListOf() }.add(handler)
        }
        return {
            lock.withLock {
                subscribers[cleanId]?.remove(handler)
            }
        }
    }

    fun send(
        senderId: String,
        recipientId: String,
        content: String,
        kind: AgentMessageKind = AgentMessageKind.MESSAGE
    ): AgentMessage {
        val cleanSender = senderId.trim()
        val cleanRecipient = recipientId.trim()
        if (cleanSender.isEmpty() || cleanRecipient.isEmpty() || content.isBlank()) {
            throw KNodeException(
                message = "AgentMessage requires non-blank senderId, recipientId, and content.",
                code = "ERR_INVALID_AGENT_MESSAGE"
            )
        }

        val (message, channel, handlers) = lock.withLock {
            messageSeq++
            val msg = AgentMessage(
                id = "msg_$messageSeq",
                senderId = cleanSender,
                recipientId = cleanRecipient,
                content = content,
                timestampMs = KNodeModuleAccess.nowMillis(),
                kind = kind
            )
            history.add(msg)
            val ch = mailboxes.getOrPut(cleanRecipient) { Channel(Channel.UNLIMITED) }
            val subs = subscribers[cleanRecipient]?.toList().orEmpty()
            Triple(msg, ch, subs)
        }

        channel.trySend(message)
        for (handler in handlers) {
            scope.launch {
                try {
                    handler(message)
                } catch (err: Throwable) {
                    if (err is CancellationException || err is Error) throw err
                    KNodeModuleAccess.logger.warn(
                        "AgentMessageBus subscriber error for '$cleanRecipient':",
                        err.message ?: err.toString()
                    )
                }
            }
        }
        return message
    }

    suspend fun awaitMessage(recipientId: String): AgentMessage {
        val cleanRecipient = recipientId.trim()
        val ch = lock.withLock {
            mailboxes.getOrPut(cleanRecipient) { Channel(Channel.UNLIMITED) }
        }
        return ch.receive()
    }

    fun tryPollMessage(recipientId: String): AgentMessage? {
        val cleanRecipient = recipientId.trim()
        val ch = lock.withLock { mailboxes[cleanRecipient] } ?: return null
        return ch.tryReceive().getOrNull()
    }

    fun historyFor(conversationId: String): List<AgentMessage> {
        val cleanId = conversationId.trim()
        return lock.withLock {
            history.filter { it.senderId == cleanId || it.recipientId == cleanId }
        }
    }

    fun closeRecipient(recipientId: String) {
        val cleanId = recipientId.trim()
        val ch = lock.withLock {
            subscribers.remove(cleanId)
            mailboxes.remove(cleanId)
        }
        ch?.close()
    }

    fun clear() {
        val channels = lock.withLock {
            val all = mailboxes.values.toList()
            mailboxes.clear()
            subscribers.clear()
            history.clear()
            all
        }
        for (ch in channels) {
            ch.close()
        }
    }
}
