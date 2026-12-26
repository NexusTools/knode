package com.nexustools.knode.ast.lex

/**
 * Pull-based token producer feeding a [TokenRingWindow] without intermediate token allocations.
 */
fun interface TokenPullSource {
    /**
     * Pushes the next token into [window] via [TokenRingWindow.pushToken] and returns `true`,
     * or returns `false` when the end of stream is reached.
     */
    fun pullNext(window: TokenRingWindow): Boolean
}
