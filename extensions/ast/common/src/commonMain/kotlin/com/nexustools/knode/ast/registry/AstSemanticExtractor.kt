package com.nexustools.knode.ast.registry

import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.source.SourceDocument

/**
 * Optional compiler-AST semantic extraction capability provided by [AstLanguagePlugin] implementations.
 */
interface AstSemanticExtractor {
    fun extract(doc: SourceDocument, options: AstParseOptions = AstParseOptions()): AstSemanticSnapshot
}
