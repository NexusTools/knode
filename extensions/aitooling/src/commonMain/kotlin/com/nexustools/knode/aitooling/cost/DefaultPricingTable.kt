package com.nexustools.knode.aitooling.cost

import com.nexustools.knode.aitooling.config.ModelPricing

/**
 * Built-in USD per-million-token pricing table mirrored from `@nexustools/aitooling`.
 */
val defaultPricingTable: Map<String, ModelPricing> = mapOf(
    // OpenAI Models
    "gpt-6-astra" to ModelPricing(inputCostPer1M = 10.00, outputCostPer1M = 50.00),
    "gpt-6.1-sol" to ModelPricing(inputCostPer1M = 2.00, outputCostPer1M = 10.00),
    "gpt-6-luna" to ModelPricing(inputCostPer1M = 0.10, outputCostPer1M = 0.50),
    "gpt-4o" to ModelPricing(inputCostPer1M = 2.50, outputCostPer1M = 10.00),
    "gpt-4o-mini" to ModelPricing(inputCostPer1M = 0.15, outputCostPer1M = 0.60),
    "o3-mini" to ModelPricing(inputCostPer1M = 1.10, outputCostPer1M = 4.40),
    "o1" to ModelPricing(inputCostPer1M = 15.00, outputCostPer1M = 60.00),
    "gpt-4-turbo" to ModelPricing(inputCostPer1M = 10.00, outputCostPer1M = 30.00),

    // Claude Models
    "claude-opus-4-8" to ModelPricing(inputCostPer1M = 15.00, outputCostPer1M = 75.00),
    "claude-sonnet-5" to ModelPricing(inputCostPer1M = 3.00, outputCostPer1M = 15.00),
    "claude-haiku-5-5" to ModelPricing(inputCostPer1M = 0.10, outputCostPer1M = 0.50),
    "claude-3-7-sonnet-latest" to ModelPricing(inputCostPer1M = 3.00, outputCostPer1M = 15.00),
    "claude-3-5-sonnet-20241022" to ModelPricing(inputCostPer1M = 3.00, outputCostPer1M = 15.00),

    // Gemini Models
    "gemini-3.8-flash" to ModelPricing(inputCostPer1M = 0.75, outputCostPer1M = 3.75),
    "gemini-3.7-flash" to ModelPricing(inputCostPer1M = 0.75, outputCostPer1M = 3.75),
    "gemini-3.6-flash" to ModelPricing(inputCostPer1M = 0.75, outputCostPer1M = 3.75),
    "gemini-3.5-flash-lite" to ModelPricing(inputCostPer1M = 0.25, outputCostPer1M = 1.25),
    "gemini-2.5-flash" to ModelPricing(inputCostPer1M = 0.075, outputCostPer1M = 0.30),
    "gemini-2.5-pro" to ModelPricing(inputCostPer1M = 1.25, outputCostPer1M = 5.00),

    // Grok Models
    "grok-4.7" to ModelPricing(inputCostPer1M = 2.00, outputCostPer1M = 6.00),
    "grok-2" to ModelPricing(inputCostPer1M = 2.00, outputCostPer1M = 10.00)
)
