package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.model.AstException
import com.nexustools.knode.ast.source.SourceSpan
import com.nexustools.knode.ast.source.TextRange

/**
 * Strict fail-fast parse error raised by [PhpCompilerParser] with exact source location.
 */
class PhpParseException(
    message: String,
    val span: SourceSpan,
    val range: TextRange,
    cause: Throwable? = null
) : AstException(message = message, cause = cause, code = "PHP_PARSE_ERROR")
