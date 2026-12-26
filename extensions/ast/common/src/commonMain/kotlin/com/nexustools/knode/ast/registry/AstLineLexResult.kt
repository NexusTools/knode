package com.nexustools.knode.ast.registry

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstLineLexState

/**
 * Output of [AstLanguagePlugin.tokenizeLineRange] containing emitted tokens and end-of-line lexer state.
 */
data class AstLineLexResult(
    val tokens: TokenBuffer,
    val endState: AstLineLexState
)
