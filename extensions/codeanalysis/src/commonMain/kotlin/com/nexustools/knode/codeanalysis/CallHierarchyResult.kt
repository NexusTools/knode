package com.nexustools.knode.codeanalysis

/**
 * Bidirectional call-hierarchy graph centered on [item].
 */
data class CallHierarchyResult(
    val item: CallHierarchyItem,
    val incomingCalls: List<CallHierarchyIncomingCall>,
    val outgoingCalls: List<CallHierarchyOutgoingCall>
)
