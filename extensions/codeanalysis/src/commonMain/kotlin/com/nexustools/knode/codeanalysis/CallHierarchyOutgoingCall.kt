package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Outgoing call site to [to] invoked from the target callable at [fromRanges].
 */
data class CallHierarchyOutgoingCall(
    val to: CallHierarchyItem,
    val fromRanges: List<TextRange>
)
