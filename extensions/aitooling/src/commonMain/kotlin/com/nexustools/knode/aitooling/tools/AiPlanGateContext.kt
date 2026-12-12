package com.nexustools.knode.aitooling.tools

/**
 * Context contract enabling AICore-style plan gating and `@`-prefixed discovery tool rules.
 */
interface AiPlanGateContext {
    val enforcePlanGate: Boolean
        get() = false
    val hasTaskListBeenCreated: Boolean
        get() = false
    val hasImplementationPlan: Boolean
        get() = false
}
