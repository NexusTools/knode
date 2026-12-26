package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Import specifier (default, namespace, or named alias pair).
 */
sealed interface JsImportSpecifier : JsCompilerNode {
    data class Named(
        val imported: String,
        val local: String,
        val isType: Boolean = false,
        override val range: TextRange,
        override val kind: String = "import_specifier"
    ) : JsImportSpecifier

    data class Default(
        val local: String,
        override val range: TextRange,
        override val kind: String = "import_default_specifier"
    ) : JsImportSpecifier

    data class Namespace(
        val local: String,
        override val range: TextRange,
        override val kind: String = "import_namespace_specifier"
    ) : JsImportSpecifier
}
