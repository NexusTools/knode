package com.nexustools.knode.aitooling.session

import com.nexustools.knode.aitooling.providers.AiReasoningLevel

/**
 * UI descriptor metadata for a selectable [AiReasoningLevel].
 */
data class ReasoningLevelDescriptor(
    val level: AiReasoningLevel,
    val title: String,
    val desc: String,
    val badge: String,
    val shortLabel: String? = null
)
