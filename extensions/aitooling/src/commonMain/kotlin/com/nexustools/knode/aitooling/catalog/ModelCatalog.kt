package com.nexustools.knode.aitooling.catalog

import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.aitooling.internal.PlatformAiTooling
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.modules.url.URLSearchParams
import kotlinx.coroutines.CancellationException

/**
 * Provides fallback model metadata and live REST `/models` discovery across all supported providers.
 */
object ModelCatalog {
    fun getFallbackModels(provider: String): List<ModelInfo> {
        val custom = AiProviderRegistry.getProvider(provider)
        if (custom != null && custom.fallbackModels.isNotEmpty()) {
            return custom.fallbackModels
        }
        return defaultModelDatabase[provider] ?: listOf(
            ModelInfo(
                id = "default-model",
                name = "Default Model",
                contextWindow = 32768,
                inputCostPer1M = 0.0,
                outputCostPer1M = 0.0
            )
        )
    }

    suspend fun fetchAvailableModels(
        provider: String,
        apiKey: String? = null,
        baseUrl: String? = null,
        fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch()
    ): List<ModelInfo> {
        val fallbacks = getFallbackModels(provider)

        try {
            val custom = AiProviderRegistry.getProvider(provider)
            if (custom != null) {
                val customModels = custom.fetchModels(apiKey, baseUrl, null)
                if (!customModels.isNullOrEmpty()) {
                    return customModels
                }
                return fallbacks
            }

            if (provider == "openai" && !apiKey.isNullOrBlank()) {
                val cleanBase = (baseUrl ?: "https://api.openai.com/v1").trim().trimEnd('/')
                val res = fetchModule.fetch(
                    "$cleanBase/models",
                    KNodeFetchRequestInit(
                        method = "GET",
                        headers = mapOf(
                            "Authorization" to "Bearer $apiKey",
                            "Accept" to "application/json"
                        )
                    )
                ).await()
                if (res.ok) {
                    val data = BinaryObjectCodec.jsonToValue(res.text().await())
                    val fetchedMap = LinkedHashMap<String, ModelInfo>()
                    for (item in fallbacks) fetchedMap[item.id] = item
                    for (m in data["data"]?.arrayElements.orEmpty()) {
                        val id = m["id"]?.asString().orEmpty()
                        if (id.startsWith("gpt-") || id.startsWith("o1") || id.startsWith("o3") || id.startsWith("o4")) {
                            if (!fetchedMap.containsKey(id)) {
                                val isThinking = id.startsWith("o") || "sol" in id || "astra" in id
                                fetchedMap[id] = ModelInfo(
                                    id = id,
                                    name = "$id (Discovered)",
                                    contextWindow = 1050000,
                                    inputCostPer1M = 2.00,
                                    outputCostPer1M = 10.00,
                                    thinking = if (isThinking) {
                                        ModelThinkingConfig(
                                            parameterName = "reasoning.effort",
                                            supportedValues = listOf("low", "medium", "high", "xhigh"),
                                            default = "medium"
                                        )
                                    } else null
                                )
                            }
                        }
                    }
                    return fetchedMap.values.toList()
                } else {
                    KNodeModuleAccess.logger.warn("Failed to dynamically fetch OpenAI models: HTTP ${res.status}")
                }
            }

            if (provider == "claude" && !apiKey.isNullOrBlank()) {
                val cleanBase = (baseUrl ?: "https://api.anthropic.com").trim().trimEnd('/')
                val endpoint = if (cleanBase.endsWith("/v1")) "$cleanBase/models" else "$cleanBase/v1/models"
                val headers = linkedMapOf(
                    "x-api-key" to apiKey,
                    "anthropic-version" to "2023-06-01",
                    "Accept" to "application/json"
                )
                if (PlatformAiTooling.isBrowserEnvironment()) {
                    headers["anthropic-dangerous-direct-browser-access"] = "true"
                }
                val res = fetchModule.fetch(
                    endpoint,
                    KNodeFetchRequestInit(method = "GET", headers = headers)
                ).await()
                if (res.ok) {
                    val data = BinaryObjectCodec.jsonToValue(res.text().await())
                    val arr = data["data"]?.arrayElements.orEmpty()
                    if (arr.isNotEmpty()) {
                        val fetchedMap = LinkedHashMap<String, ModelInfo>()
                        for (item in fallbacks) fetchedMap[item.id] = item
                        for (m in arr) {
                            val id = m["id"]?.asString().orEmpty()
                            if (id.isNotBlank() && !fetchedMap.containsKey(id)) {
                                val displayName = m["display_name"]?.asString()?.takeIf { it.isNotBlank() } ?: id
                                fetchedMap[id] = ModelInfo(
                                    id = id,
                                    name = displayName,
                                    contextWindow = 200000,
                                    inputCostPer1M = 3.00,
                                    outputCostPer1M = 15.00,
                                    thinking = if ("3-7" in id || "5" in id) {
                                        ModelThinkingConfig(
                                            parameterName = "thinking.type",
                                            supportedValues = listOf("adaptive", "low", "medium", "high"),
                                            default = "adaptive"
                                        )
                                    } else null
                                )
                            }
                        }
                        return fetchedMap.values.toList()
                    }
                } else {
                    KNodeModuleAccess.logger.warn("Failed to dynamically fetch Claude models: HTTP ${res.status}")
                }
            }

            if (provider == "gemini" && !apiKey.isNullOrBlank()) {
                val cleanBase = (baseUrl ?: "https://generativelanguage.googleapis.com").trim().trimEnd('/')
                val endpoint = "$cleanBase/v1beta/models?key=${URLSearchParams.encodeFormComponent(apiKey)}"
                val res = fetchModule.fetch(
                    endpoint,
                    KNodeFetchRequestInit(method = "GET", headers = mapOf("Accept" to "application/json"))
                ).await()
                if (res.ok) {
                    val data = BinaryObjectCodec.jsonToValue(res.text().await())
                    val arr = data["models"]?.arrayElements.orEmpty()
                    if (arr.isNotEmpty()) {
                        val fetchedMap = LinkedHashMap<String, ModelInfo>()
                        for (item in fallbacks) fetchedMap[item.id] = item
                        for (m in arr) {
                            val rawName = m["name"]?.asString().orEmpty()
                            val methods = m["supportedGenerationMethods"]?.arrayElements?.mapNotNull { it.asString() }.orEmpty()
                            if (rawName.isNotBlank() && "generateContent" in methods) {
                                val id = rawName.removePrefix("models/")
                                if (!fetchedMap.containsKey(id)) {
                                    val displayName = m["displayName"]?.asString()?.takeIf { it.isNotBlank() } ?: id
                                    val inputLimit = m["inputTokenLimit"]?.let { if (it.isNull) null else it.asInt() } ?: 1048576
                                    fetchedMap[id] = ModelInfo(
                                        id = id,
                                        name = displayName,
                                        contextWindow = inputLimit,
                                        inputCostPer1M = 0.75,
                                        outputCostPer1M = 3.75,
                                        thinking = if ("3." in id || "pro" in id) {
                                            ModelThinkingConfig(
                                                parameterName = "thinkingConfig.thinkingLevel",
                                                supportedValues = listOf("low", "medium", "high"),
                                                default = "high"
                                            )
                                        } else null
                                    )
                                }
                            }
                        }
                        return fetchedMap.values.toList()
                    }
                } else {
                    KNodeModuleAccess.logger.warn("Failed to dynamically fetch Gemini models: HTTP ${res.status}")
                }
            }

            if (provider == "grok" && !apiKey.isNullOrBlank()) {
                val cleanBase = (baseUrl ?: "https://api.x.ai/v1").trim().trimEnd('/')
                val res = fetchModule.fetch(
                    "$cleanBase/models",
                    KNodeFetchRequestInit(
                        method = "GET",
                        headers = mapOf(
                            "Authorization" to "Bearer $apiKey",
                            "Accept" to "application/json"
                        )
                    )
                ).await()
                if (res.ok) {
                    val data = BinaryObjectCodec.jsonToValue(res.text().await())
                    val fetchedMap = LinkedHashMap<String, ModelInfo>()
                    for (item in fallbacks) fetchedMap[item.id] = item
                    for (m in data["data"]?.arrayElements.orEmpty()) {
                        val id = m["id"]?.asString().orEmpty()
                        if (id.isNotBlank() && !fetchedMap.containsKey(id)) {
                            fetchedMap[id] = ModelInfo(
                                id = id,
                                name = "$id (xAI Discovered)",
                                contextWindow = 500000,
                                inputCostPer1M = 2.00,
                                outputCostPer1M = 6.00,
                                thinking = if ("4" in id) {
                                    ModelThinkingConfig(
                                        parameterName = "reasoning.effort",
                                        supportedValues = listOf("low", "medium", "high", "xhigh"),
                                        default = "high"
                                    )
                                } else null
                            )
                        }
                    }
                    return fetchedMap.values.toList()
                } else {
                    KNodeModuleAccess.logger.warn("Failed to dynamically fetch Grok models: HTTP ${res.status}")
                }
            }

            if (provider == "custom-openai" || provider == "lmstudio") {
                var cleanUrl = (baseUrl ?: "").trim().trimEnd('/')
                if (provider == "lmstudio") {
                    if (cleanUrl.isEmpty()) return emptyList()
                    if (!cleanUrl.endsWith("/v1")) {
                        cleanUrl += "/v1"
                    }
                }
                if (cleanUrl.isEmpty()) return emptyList()

                val headers = linkedMapOf("Accept" to "application/json")
                if (!apiKey.isNullOrBlank()) {
                    headers["Authorization"] = "Bearer $apiKey"
                }
                val res = fetchModule.fetch(
                    "$cleanUrl/models",
                    KNodeFetchRequestInit(method = "GET", headers = headers)
                ).await()
                if (res.ok) {
                    val data = BinaryObjectCodec.jsonToValue(res.text().await())
                    val arr = data["data"]?.arrayElements.orEmpty()
                    if (arr.isNotEmpty()) {
                        val labelSuffix = if (provider == "lmstudio") "LM Studio" else "Local Endpoint"
                        return arr.mapNotNull { m ->
                            val id = m["id"]?.asString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                            val ctxWin = m["context_length"]?.let { if (it.isNull) null else it.asInt() }
                                ?: m["contextWindow"]?.let { if (it.isNull) null else it.asInt() }
                                ?: 16384
                            ModelInfo(
                                id = id,
                                name = "$id ($labelSuffix)",
                                contextWindow = ctxWin,
                                inputCostPer1M = 0.0,
                                outputCostPer1M = 0.0,
                                parameters = m["params"]?.asString(),
                                description = m["description"]?.asString()
                            )
                        }
                    }
                } else {
                    KNodeModuleAccess.logger.warn("Failed to dynamically fetch $provider models: HTTP ${res.status}")
                }
                return emptyList()
            }
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            KNodeModuleAccess.logger.warn("Failed to dynamically fetch models for $provider:", err.message ?: err.toString())
        }

        return fallbacks
    }
}
