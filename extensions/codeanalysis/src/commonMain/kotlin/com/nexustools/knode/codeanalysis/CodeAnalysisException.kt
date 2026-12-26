package com.nexustools.knode.codeanalysis

import com.nexustools.knode.exception.KNodeException

/**
 * Typed exception raised for workspace, indexing, semantic analysis, linting,
 * and refactoring failures in `codeanalysis`.
 */
open class CodeAnalysisException(
    message: String,
    cause: Throwable? = null,
    code: String? = null
) : KNodeException(message, cause, code)
