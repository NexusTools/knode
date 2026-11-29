package com.nexustools.knode.jest.expect

/**
 * Internal wrapper distinguishing `expect.suspending { ... }` blocks from synchronous thunks.
 */
internal class JestSuspendingThunk(
    val block: suspend () -> Any?
)
