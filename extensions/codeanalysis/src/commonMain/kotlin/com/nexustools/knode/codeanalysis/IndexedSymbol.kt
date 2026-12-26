package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Rich semantic symbol indexed from an analyzed source document.
 */
data class IndexedSymbol(
    val id: String,
    val name: String,
    val qualifiedName: String,
    val kind: SymbolKind,
    val uri: String,
    val languageId: String,
    val range: TextRange,
    val selectionRange: TextRange,
    val containerId: String? = null,
    val containerQualifiedName: String? = null,
    val visibility: SymbolVisibility = SymbolVisibility.PUBLIC,
    val typeText: String? = null,
    val returnType: String? = null,
    val parameters: List<ParameterInfo> = emptyList(),
    val superTypes: List<String> = emptyList(),
    val isMutable: Boolean = true,
    val isStatic: Boolean = false,
    val isAbstract: Boolean = false,
    val isAsync: Boolean = false,
    val isDeprecated: Boolean = false,
    val docComment: String? = null,
    val signature: String? = null,
    val scopeId: Int = 0
) {
    fun location(): DocumentLocation = DocumentLocation(uri, selectionRange)

    fun isTypeDeclaration(): Boolean = when (kind) {
        SymbolKind.CLASS,
        SymbolKind.INTERFACE,
        SymbolKind.ENUM,
        SymbolKind.STRUCT,
        SymbolKind.TRAIT,
        SymbolKind.PROTOCOL,
        SymbolKind.TYPE_ALIAS,
        SymbolKind.TABLE -> true
        else -> false
    }

    fun isCallable(): Boolean = when (kind) {
        SymbolKind.FUNCTION,
        SymbolKind.METHOD,
        SymbolKind.CONSTRUCTOR -> true
        else -> false
    }
}
