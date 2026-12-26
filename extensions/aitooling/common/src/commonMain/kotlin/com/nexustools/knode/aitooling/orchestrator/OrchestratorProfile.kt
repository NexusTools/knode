package com.nexustools.knode.aitooling.orchestrator

import com.nexustools.knode.codecs.BinaryValue

/**
 * Complete Planner + Executor-Pool + Policy profile for [OrchestratorSessionEngine].
 */
data class OrchestratorProfile(
    val id: String = "default",
    val name: String = "Default Orchestrator",
    val description: String = "",
    val planner: OrchestratorPlannerConfig = OrchestratorPlannerConfig(
        providerType = "openai",
        modelId = "gpt-5.4"
    ),
    val executorPool: List<OrchestratorExecutorSlot> = emptyList(),
    val policy: OrchestratorPolicy = OrchestratorPolicy()
) {
    fun toBinaryValue(): BinaryValue = OrchestratorProfileSchema.toBinaryValue(this)

    fun toJson(pretty: Boolean = true): String = OrchestratorProfileSchema.toJson(this, pretty = pretty)

    companion object {
        fun fromBinaryValue(value: BinaryValue): OrchestratorProfile =
            OrchestratorProfileSchema.fromBinaryValue(value)

        fun fromJson(json: String): OrchestratorProfile =
            OrchestratorProfileSchema.fromJson(json)
    }
}
