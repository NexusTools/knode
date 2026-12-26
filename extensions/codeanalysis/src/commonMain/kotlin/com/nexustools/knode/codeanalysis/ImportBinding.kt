package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Module, package, header, or stylesheet import binding within a file.
 */
data class ImportBinding(
    val uri: String,
    val specifier: String,
    val importedName: String? = null,
    val localName: String? = null,
    val alias: String? = null,
    val isWildcard: Boolean = false,
    val isTypeOnly: Boolean = false,
    val range: TextRange = TextRange.EMPTY,
    val localRange: TextRange = TextRange.EMPTY
) {
    val effectiveLocalName: String?
        get() = alias ?: localName ?: importedName ?: specifier.substringAfterLast('.').substringAfterLast('/').substringAfterLast('\\').takeIf { it.isNotEmpty() && !isWildcard }
}
