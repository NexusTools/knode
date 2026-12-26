package com.nexustools.knode.aitooling.antigravity

import com.nexustools.knode.aitooling.cost.CostCalculator
import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import com.nexustools.knode.aitooling.providers.OpenAiWire
import com.nexustools.knode.aitooling.providers.ProviderResponse
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.runtime.KNodeProcess

/**
 * Sanctioned Connect HTTP+JSON client for Antigravity Language Server
 * (`ANTIGRAVITY_LS_ADDRESS` + `ANTIGRAVITY_CSRF_TOKEN` with `Connect-Protocol-Version: 1`).
 *
 * Never performs local port scanning, process probing, or private storage inspection; requires
 * explicit Connect service address and CSRF token via constructor arguments or environment.
 */
class AntigravityConversationServiceBridge(
    private val address: String? = null,
    private val csrfToken: String? = null,
    private val servicePath: String = DEFAULT_SERVICE_PATH,
    private val fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch()
) {
    private fun resolveEndpoint(): Pair<String, String> {
        val rawAddr = (address?.takeIf { it.isNotBlank() }
            ?: KNodeProcess.env[ENV_LS_ADDRESS]?.takeIf { it.isNotBlank() })
            ?.trim()
            ?.trimEnd('/')
            ?: throw KNodeException(
                "Antigravity Connect service address missing; configure $ENV_LS_ADDRESS or pass address explicitly",
                code = "ERR_ANTIGRAVITY_NOT_CONFIGURED"
            )
        val normalizedAddr = if (rawAddr.startsWith("http://") || rawAddr.startsWith("https://")) {
            rawAddr
        } else {
            "http://$rawAddr"
        }
        val token = (csrfToken?.takeIf { it.isNotBlank() }
            ?: KNodeProcess.env[ENV_CSRF_TOKEN]?.takeIf { it.isNotBlank() })
            ?.trim()
            ?: throw KNodeException(
                "Antigravity CSRF token missing; configure $ENV_CSRF_TOKEN or pass csrfToken explicitly",
                code = "ERR_ANTIGRAVITY_NOT_CONFIGURED"
            )
        return normalizedAddr to token
    }

    private suspend fun callConnectUnary(
        rpcName: String,
        requestBody: BinaryValue,
        signal: KNodeAbortSignal? = null
    ): BinaryValue {
        val (baseUrl, token) = resolveEndpoint()
        val cleanService = servicePath.trim('/')
        val url = "$baseUrl/$cleanService/$rpcName"
        val jsonBody = BinaryObjectCodec.valueToJson(requestBody)
        val response = fetchModule.fetch(
            url,
            KNodeFetchRequestInit(
                method = "POST",
                headers = mapOf(
                    "Connect-Protocol-Version" to CONNECT_PROTOCOL_VERSION,
                    "X-Codeium-Csrf-Token" to token,
                    "Content-Type" to "application/json",
                    "Accept" to "application/json"
                ),
                body = KNodeBuffer.from(jsonBody),
                signal = signal
            )
        ).await()
        val textBody = response.text().await()
        if (!response.ok) {
            throw KNodeException(
                "Antigravity Connect RPC $rpcName failed (HTTP ${response.status}): $textBody",
                code = "ERR_ANTIGRAVITY_RPC_${response.status}"
            )
        }
        if (textBody.isBlank()) return BinaryValue.ofObject(emptyMap())
        val parsed = BinaryObjectCodec.jsonToValue(textBody)
        val connectCode = parsed["code"]?.asString()
        if (!connectCode.isNullOrBlank()) {
            val errMsg = parsed["message"]?.asString() ?: "Connect RPC error"
            throw KNodeException(
                "Antigravity Connect RPC $rpcName returned error '$connectCode': $errMsg",
                code = "ERR_ANTIGRAVITY_CONNECT_$connectCode"
            )
        }
        return parsed
    }

    suspend fun createConversation(
        title: String = "",
        model: String = "",
        systemPrompt: String = "",
        metadata: Map<String, String> = emptyMap(),
        signal: KNodeAbortSignal? = null
    ): AntigravityConversationRecord {
        val req = linkedMapOf<String, BinaryValue>()
        if (title.isNotEmpty()) req["title"] = BinaryValue.ofString(title)
        if (model.isNotEmpty()) req["model"] = BinaryValue.ofString(model)
        if (systemPrompt.isNotEmpty()) req["systemPrompt"] = BinaryValue.ofString(systemPrompt)
        if (metadata.isNotEmpty()) {
            req["metadata"] = BinaryValue.ofObject(metadata.mapValues { BinaryValue.ofString(it.value) })
        }
        val res = callConnectUnary("CreateConversation", BinaryValue.ofObject(req), signal)
        return AntigravityConversationRecord.fromBinaryValue(res)
    }

    suspend fun listConversations(
        limit: Int = 50,
        pageToken: String? = null,
        signal: KNodeAbortSignal? = null
    ): List<AntigravityConversationRecord> {
        val req = linkedMapOf<String, BinaryValue>(
            "pageSize" to BinaryValue.ofInt(limit.coerceAtLeast(1))
        )
        if (!pageToken.isNullOrBlank()) {
            req["pageToken"] = BinaryValue.ofString(pageToken)
        }
        val res = callConnectUnary("ListConversations", BinaryValue.ofObject(req), signal)
        return res["conversations"]?.arrayElements.orEmpty().map(AntigravityConversationRecord::fromBinaryValue)
    }

    suspend fun getConversation(
        conversationId: String,
        signal: KNodeAbortSignal? = null
    ): AntigravityConversationRecord {
        if (conversationId.isBlank()) {
            throw KNodeException("conversationId must not be blank", code = "ERR_INVALID_ARGUMENT")
        }
        val req = BinaryValue.ofObject(mapOf("conversationId" to BinaryValue.ofString(conversationId)))
        val res = callConnectUnary("GetConversation", req, signal)
        return AntigravityConversationRecord.fromBinaryValue(res)
    }

    suspend fun updateConversation(
        record: AntigravityConversationRecord,
        signal: KNodeAbortSignal? = null
    ): AntigravityConversationRecord {
        if (record.conversationId.isBlank()) {
            throw KNodeException("record.conversationId must not be blank", code = "ERR_INVALID_ARGUMENT")
        }
        val req = BinaryValue.ofObject(
            linkedMapOf(
                "conversationId" to BinaryValue.ofString(record.conversationId),
                "conversation" to record.toBinaryValue()
            )
        )
        val res = callConnectUnary("UpdateConversation", req, signal)
        val parsed = AntigravityConversationRecord.fromBinaryValue(res)
        return if (parsed.conversationId.isNotEmpty()) parsed else record
    }

    suspend fun deleteConversation(
        conversationId: String,
        signal: KNodeAbortSignal? = null
    ): Boolean {
        if (conversationId.isBlank()) {
            throw KNodeException("conversationId must not be blank", code = "ERR_INVALID_ARGUMENT")
        }
        val req = BinaryValue.ofObject(mapOf("conversationId" to BinaryValue.ofString(conversationId)))
        val res = callConnectUnary("DeleteConversation", req, signal)
        return res["deleted"]?.asBoolean() ?: true
    }

    suspend fun sendMessage(
        model: String,
        history: List<ChatHistoryItem>,
        userPrompt: String,
        conversationId: String? = null,
        reasoningEffort: String? = null,
        signal: KNodeAbortSignal? = null
    ): ProviderResponse {
        val convId = if (!conversationId.isNullOrBlank()) {
            conversationId
        } else {
            createConversation(model = model, signal = signal).conversationId
        }
        val messages = OpenAiWire.buildHistoryMessages(history, userPrompt)
        val req = linkedMapOf<String, BinaryValue>(
            "conversationId" to BinaryValue.ofString(convId),
            "model" to BinaryValue.ofString(model),
            "messages" to BinaryValue.ofArray(messages),
            "prompt" to BinaryValue.ofString(userPrompt)
        )
        if (!reasoningEffort.isNullOrBlank()) {
            req["reasoningEffort"] = BinaryValue.ofString(reasoningEffort)
        }
        val res = callConnectUnary("SendMessage", BinaryValue.ofObject(req), signal)
        val text = res["text"]?.asString()
            ?: res["content"]?.asString()
            ?: res["response"]?.get("text")?.asString()
            ?: res["message"]?.get("content")?.asString()
            ?: ""
        val usage = res["usage"]
        val inputTokens = usage?.get("inputTokens")?.asInt()
            ?: usage?.get("promptTokens")?.asInt()
            ?: usage?.get("prompt_tokens")?.asInt()
            ?: 0
        val outputTokens = usage?.get("outputTokens")?.asInt()
            ?: usage?.get("completionTokens")?.asInt()
            ?: usage?.get("completion_tokens")?.asInt()
            ?: 0
        val costUSD = CostCalculator.calculateCost(model, inputTokens, outputTokens).totalCostUSD
        return ProviderResponse(
            text = text,
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            costUSD = costUSD
        )
    }

    companion object {
        const val ENV_LS_ADDRESS: String = "ANTIGRAVITY_LS_ADDRESS"
        const val ENV_CSRF_TOKEN: String = "ANTIGRAVITY_CSRF_TOKEN"
        const val CONNECT_PROTOCOL_VERSION: String = "1"
        const val DEFAULT_SERVICE_PATH: String = "exa.language_server_pb.LanguageServerService"
    }
}
