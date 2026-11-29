package com.nexustools.knode.jest.mock

/**
 * Internal marker exposing [MockFunctionState] uniformly across arity-typed mocks and spies.
 */
internal interface HasMockState {
    val mock: MockFunctionState
}
