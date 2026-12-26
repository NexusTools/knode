package com.nexustools.knode.ast.model

/**
 * Text replacement edit replacing `[startOffset, oldEndOffset)` with [newText].
 */
data class AstIncrementalEdit(
    val startOffset: Int,
    val oldEndOffset: Int,
    val newText: String
) {
    init {
        if (startOffset < 0 || oldEndOffset < startOffset) {
            throw AstException(
                "Invalid AstIncrementalEdit(startOffset=$startOffset, oldEndOffset=$oldEndOffset)",
                code = "AST_INVALID_EDIT"
            )
        }
    }

    fun applyTo(text: String): String {
        if (oldEndOffset > text.length) {
            throw AstException(
                "AstIncrementalEdit oldEndOffset=$oldEndOffset exceeds text length ${text.length}",
                code = "AST_EDIT_OUT_OF_BOUNDS"
            )
        }
        return buildString(text.length - (oldEndOffset - startOffset) + newText.length) {
            append(text, 0, startOffset)
            append(newText)
            append(text, oldEndOffset, text.length)
        }
    }
}
