package com.nexustools.knode.jest.runner

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Process-wide registry of [JestEnvironment] hooks applied to every [JestRunnerEngine] execution,
 * used by host test harnesses (such as Robolectric sandboxes) to isolate state per suite/test.
 */
object JestEnvironmentRegistry {
    private val lock = KNodePlatformLock()
    private val environments = mutableListOf<JestEnvironment>()

    fun register(environment: JestEnvironment) {
        lock.withLock {
            if (environments.none { it === environment }) {
                environments.add(environment)
            }
        }
    }

    fun unregister(environment: JestEnvironment) {
        lock.withLock {
            environments.removeAll { it === environment }
        }
    }

    fun all(): List<JestEnvironment> = lock.withLock {
        environments.toList()
    }

    fun clear() {
        lock.withLock {
            environments.clear()
        }
    }
}
