package com.nexustools.knode.aitooling.session

import com.nexustools.knode.aitooling.providers.AiReasoningLevel

/**
 * Default reasoning level options (`low`, `medium`, `max`) mirrored from `@nexustools/aitooling`.
 */
val DEFAULT_REASONING_LEVEL_OPTIONS: List<ReasoningLevelDescriptor> = listOf(
    ReasoningLevelDescriptor(
        level = AiReasoningLevel.LOW,
        title = "Low Reasoning",
        desc = "Quick thinking for fast single-tool edits & inspections",
        badge = "LOW",
        shortLabel = "Low"
    ),
    ReasoningLevelDescriptor(
        level = AiReasoningLevel.MEDIUM,
        title = "Medium Reasoning",
        desc = "Balanced multi-step planning for layers, vectors & filters",
        badge = "MED",
        shortLabel = "Med"
    ),
    ReasoningLevelDescriptor(
        level = AiReasoningLevel.MAX,
        title = "Max Reasoning",
        desc = "Deepest artistic & architectural thinking for complex scenes",
        badge = "MAX",
        shortLabel = "Max"
    )
)
