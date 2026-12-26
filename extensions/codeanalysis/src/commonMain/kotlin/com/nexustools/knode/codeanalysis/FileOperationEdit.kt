package com.nexustools.knode.codeanalysis

/**
 * Single file create, rename, or delete operation inside a [WorkspaceEdit].
 */
data class FileOperationEdit(
    val kind: FileOperationKind,
    val uri: String,
    val newUri: String? = null,
    val initialContent: String? = null
)
