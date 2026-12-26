package com.nexustools.knode.codeanalysis

/**
 * Inline editor hint anchored at a document character [offset].
 */
data class InlayHint(
    val offset: Int,
    val label: String,
    val kind: InlayHintKind,
    val paddingLeft: Boolean = false,
    val paddingRight: Boolean = false
)
