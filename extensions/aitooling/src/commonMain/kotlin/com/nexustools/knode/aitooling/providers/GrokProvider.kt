package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.api.KNodeFetchModule

/**
 * Direct completion provider for xAI Grok using OpenAI-compatible endpoints at `https://api.x.ai/v1`.
 */
open class GrokProvider(
    apiKey: String,
    model: String = "grok-2",
    customPricing: Map<String, ModelPricing>? = null,
    fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch()
) : OpenAIProvider(
    apiKey = apiKey,
    model = model,
    customPricing = customPricing,
    baseUrl = "https://api.x.ai/v1",
    fetchModule = fetchModule
) {
    override val providerId: String = "grok"
}
