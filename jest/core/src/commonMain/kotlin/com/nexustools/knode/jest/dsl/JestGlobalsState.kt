package com.nexustools.knode.jest.dsl

import com.nexustools.knode.jest.expect.ExpectFactory
import com.nexustools.knode.jest.mock.JestController

internal object JestGlobalsState {
    val controller: JestController = JestController()
    val expectFactory: ExpectFactory = ExpectFactory(
        jestController = controller,
        snapshotManagerProvider = { JestTestContext.currentOrNull()?.snapshotManager },
        contextProvider = { JestTestContext.currentOrNull() }
    )
}
