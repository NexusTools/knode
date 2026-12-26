package com.nexustools.knode.codeanalysis

/**
 * Result returned after atomically applying a [WorkspaceEdit], including an inverse [undoEdit].
 */
data class ApplyEditResult(
    val modifiedUris: List<String>,
    val undoEdit: WorkspaceEdit
)
