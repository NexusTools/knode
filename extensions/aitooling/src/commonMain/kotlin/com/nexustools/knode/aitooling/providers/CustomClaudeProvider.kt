package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.api.KNodeFetchModule

/**
 * Direct completion provider for custom Anthropic-compatible endpoints.
 */
class CustomClaudeProvider(
    baseUrl: String,
    apiKey: String,
    model: String,
    customPricing: Map<String, ModelPricing>? = null,
    fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch()
) : ClaudeProvider(
    apiKey = apiKey.ifBlank { "custom-key" },
    model = model.ifBlank { "custom-claude" },
    customPricing = customPricing,
    baseUrl = baseUrl.ifBlank { "http://localhost:8080" },
    fetchModule = fetchModule
) {
    override val providerId: String = "custom-claude"
}
