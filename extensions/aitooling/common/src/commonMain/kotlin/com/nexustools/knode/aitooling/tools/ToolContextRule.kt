package com.nexustools.knode.aitooling.tools

/**
 * Context-specific availability rule for a [Tool] or [AbstractAiTool].
 */
data class ToolContextRule<TContext>(
    val whenPredicate: ((TContext) -> Boolean)? = null,
    val requiresPlanOrTaskList: Boolean = false,
    val hideAfterPlanOrTaskList: Boolean = false,
    val category: AiToolCategory? = null,
    val icon: String? = null
) {
    fun mergedWith(overrideRule: ToolContextRule<TContext>?): ToolContextRule<TContext> {
        if (overrideRule == null) return this
        return ToolContextRule(
            whenPredicate = overrideRule.whenPredicate ?: whenPredicate,
            requiresPlanOrTaskList = overrideRule.requiresPlanOrTaskList || requiresPlanOrTaskList,
            hideAfterPlanOrTaskList = overrideRule.hideAfterPlanOrTaskList || hideAfterPlanOrTaskList,
            category = overrideRule.category ?: category,
            icon = overrideRule.icon ?: icon
        )
    }
}
