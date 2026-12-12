package com.nexustools.knode.aitooling.parser

/**
 * Result of splitting `<think>...</think>` reasoning blocks from visible assistant reply text.
 */
data class LiveThinkingAndReply(
    val thinkingText: String,
    val visibleReplyText: String,
    val isThinkingOpen: Boolean
)

/**
 * Extracts `<think>...</think>` blocks from accumulated streaming assistant text so UI components
 * can live-render collapsible reasoning blocks alongside visible reply text.
 */
fun extractLiveThinkingAndReply(
    rawAccumulatedContent: String,
    explicitReasoningAccumulated: String = ""
): LiveThinkingAndReply {
    var thinkingText = explicitReasoningAccumulated
    var visibleReplyText = rawAccumulatedContent
    var isThinkingOpen = false

    val thinkStartIdx = visibleReplyText.indexOf("<think>")
    if (thinkStartIdx != -1) {
        val thinkEndIdx = visibleReplyText.indexOf("</think>")
        if (thinkEndIdx != -1 && thinkEndIdx > thinkStartIdx) {
            val extractedThink = visibleReplyText.substring(thinkStartIdx + 7, thinkEndIdx)
            thinkingText = (if (thinkingText.isNotEmpty()) "$thinkingText\n" else "") + extractedThink
            visibleReplyText =
                visibleReplyText.substring(0, thinkStartIdx) +
                visibleReplyText.substring(thinkEndIdx + 8)
        } else {
            isThinkingOpen = true
            val partialThink = visibleReplyText.substring(thinkStartIdx + 7)
            thinkingText = (if (thinkingText.isNotEmpty()) "$thinkingText\n" else "") + partialThink
            visibleReplyText = visibleReplyText.substring(0, thinkStartIdx)
        }
    }

    return LiveThinkingAndReply(
        thinkingText = thinkingText.trim(),
        visibleReplyText = visibleReplyText.trim(),
        isThinkingOpen = isThinkingOpen
    )
}
