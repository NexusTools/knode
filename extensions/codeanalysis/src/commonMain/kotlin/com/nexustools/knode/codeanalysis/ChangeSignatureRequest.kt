package com.nexustools.knode.codeanalysis

/**
 * Refactoring request describing a signature transformation (rename, return type, parameter add/remove/reorder).
 */
data class ChangeSignatureRequest(
    val targetUri: String,
    val offset: Int,
    val newName: String? = null,
    val newReturnType: String? = null,
    val parameters: List<ParameterChange>
)
