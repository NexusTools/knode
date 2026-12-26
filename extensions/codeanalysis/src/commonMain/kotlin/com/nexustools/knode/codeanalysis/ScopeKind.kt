package com.nexustools.knode.codeanalysis

/**
 * Lexical scope category within a document's [SymbolTable].
 */
enum class ScopeKind {
    FILE,
    MODULE,
    NAMESPACE,
    CLASS,
    FUNCTION,
    BLOCK,
    LOOP
}
