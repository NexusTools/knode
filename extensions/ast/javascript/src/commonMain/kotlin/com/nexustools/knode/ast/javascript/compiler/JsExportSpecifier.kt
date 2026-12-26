package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Named export specifier (`local as exported`).
 */
data class JsExportSpecifier(
    val local: String,
    val exported: String,
    val isType: Boolean = false,
    override val range: TextRange,
    override val kind: String = "export_specifier"
) : JsCompilerNode
