package com.nexustools.knode.ast.model

import com.nexustools.knode.ast.lex.SymbolInterner

/**
 * Configuration options governing tokenization and parsing behavior.
 */
data class AstParseOptions(
    val mode: AstParseMode = AstParseMode.COMPACT_AST,
    val filePath: String = "<anonymous>",
    val dialectFlags: Int = 0,
    val collectComments: Boolean = false,
    val errorRecovery: Boolean = true,
    val maxDiagnostics: Int = 256,
    val budgetCheck: (() -> Unit)? = null,
    val symbolInterner: SymbolInterner? = null
)
