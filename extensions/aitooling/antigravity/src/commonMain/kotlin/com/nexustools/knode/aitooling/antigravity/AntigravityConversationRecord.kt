package com.nexustools.knode.aitooling.antigravity

import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import com.nexustools.knode.codecs.BinaryValue

/**
 * Sanctioned conversation resource exchanged with Antigravity Connect HTTP+JSON
 * `ConversationService` (`CreateConversation`, `ListConversations`, `GetConversation`,
 * `UpdateConversation`, `DeleteConversation`).
 */
data class AntigravityConversationRecord(
    val conversationId: String,
    val title: String = "",
    val model: String = "",
    val systemPrompt: String = "",
    val messages: List<ChatHistoryItem> = emptyList(),
    val metadata: Map<String, String> = emptyMap(),
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
) {
    fun toBinaryValue(): BinaryValue {
        val fields = linkedMapOf<String, BinaryValue>()
        if (conversationId.isNotEmpty()) {
            fields["conversationId"] = BinaryValue.ofString(conversationId)
        }
        if (title.isNotEmpty()) {
            fields["title"] = BinaryValue.ofString(title)
        }
        if (model.isNotEmpty()) {
            fields["model"] = BinaryValue.ofString(model)
        }
        if (systemPrompt.isNotEmpty()) {
            fields["systemPrompt"] = BinaryValue.ofString(systemPrompt)
        }
        if (messages.isNotEmpty()) {
            fields["messages"] = BinaryValue.ofArray(
                messages.map { item ->
                    BinaryValue.ofObject(
                        linkedMapOf(
                            "role" to BinaryValue.ofString(item.type),
                            "content" to BinaryValue.ofString(item.text)
                        )
                    )
                }
            )
        }
        if (metadata.isNotEmpty()) {
            fields["metadata"] = BinaryValue.ofObject(
                metadata.mapValues { BinaryValue.ofString(it.value) }
            )
        }
        if (createdAtMs > 0L) {
            fields["createdAtMs"] = BinaryValue.ofLong(createdAtMs)
        }
        if (updatedAtMs > 0L) {
            fields["updatedAtMs"] = BinaryValue.ofLong(updatedAtMs)
        }
        return BinaryValue.ofObject(fields)
    }

    companion object {
        fun fromBinaryValue(value: BinaryValue): AntigravityConversationRecord {
            val container = value["conversation"]?.takeIf { it.isObject || it.isMap } ?: value
            val conversationId = container["conversationId"]?.asString()
                ?: container["conversation_id"]?.asString()
                ?: container["id"]?.asString()
                ?: ""
            val title = container["title"]?.asString().orEmpty()
            val model = container["model"]?.asString().orEmpty()
            val systemPrompt = container["systemPrompt"]?.asString()
                ?: container["system_prompt"]?.asString()
                ?: ""
            val parsedMessages = container["messages"]?.arrayElements.orEmpty().map { msg ->
                ChatHistoryItem(
                    type = msg["role"]?.asString() ?: msg["type"]?.asString() ?: "user",
                    text = msg["content"]?.asString() ?: msg["text"]?.asString() ?: ""
                )
            }
            val parsedMeta = LinkedHashMap<String, String>()
            val metaNode = container["metadata"]
            if (metaNode != null && (metaNode.isObject || metaNode.isMap)) {
                for ((k, v) in metaNode.mapEntries) {
                    parsedMeta[k] = v.asString() ?: v.toString()
                }
            }
            val created = container["createdAtMs"]?.asLong()
                ?: container["created_at_ms"]?.asLong()
                ?: 0L
            val updated = container["updatedAtMs"]?.asLong()
                ?: container["updated_at_ms"]?.asLong()
                ?: 0L
            return AntigravityConversationRecord(
                conversationId = conversationId,
                title = title,
                model = model,
                systemPrompt = systemPrompt,
                messages = parsedMessages,
                metadata = parsedMeta,
                createdAtMs = created,
                updatedAtMs = updated
            )
        }
    }
}
