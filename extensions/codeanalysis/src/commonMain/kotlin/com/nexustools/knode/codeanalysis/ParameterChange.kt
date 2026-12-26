package com.nexustools.knode.codeanalysis

/**
 * Parameter transformation entry for [ChangeSignatureRequest].
 *
 * When [originalIndex] is non-negative, the existing parameter at that index is preserved
 * (and optionally renamed/retyped/reordered); when `null`, a new parameter is inserted
 * using [defaultArgumentValue] at existing call sites.
 */
data class ParameterChange(
    val name: String,
    val typeText: String? = null,
    val originalIndex: Int? = null,
    val defaultValue: String? = null,
    val defaultArgumentValue: String? = null
)
