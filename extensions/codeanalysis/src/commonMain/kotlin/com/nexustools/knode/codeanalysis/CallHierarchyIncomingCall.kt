package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Incoming call site from [from] invoking the target callable at [fromRanges].
 */
data class CallHierarchyIncomingCall(
    val from: CallHierarchyItem,
    val fromRanges: List<TextRange>
)
