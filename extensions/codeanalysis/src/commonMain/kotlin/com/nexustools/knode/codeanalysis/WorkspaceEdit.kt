package com.nexustools.knode.codeanalysis

/**
 * Atomic multi-file text and filesystem edit transaction.
 */
data class WorkspaceEdit(
    val textEdits: List<TextFileEdit> = emptyList(),
    val fileOperations: List<FileOperationEdit> = emptyList(),
    val description: String = ""
) {
    val isEmpty: Boolean
        get() = textEdits.all { it.edits.isEmpty() } && fileOperations.isEmpty()
}
