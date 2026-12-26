package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.model.AstException
import com.nexustools.knode.ast.source.SourceSpan
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed syntax / strict-mode error thrown by [JsCompilerParser].
 */
class JsParseException(
    message: String,
    val span: SourceSpan,
    val range: TextRange
) : AstException(message, code = "AST_JS_PARSE_ERROR")
