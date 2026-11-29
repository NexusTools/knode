package com.nexustools.knode.jest.dsl

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Multiplatform registry collecting declared [JestSuiteNode] roots and tracking active DSL scope nesting.
 */
object JestSuiteRegistry {
    private val lock = KNodePlatformLock()
    private val registeredSuites = mutableListOf<JestSuiteNode>()
    private val scopeStack = mutableListOf<JestSuiteNode>()
    private var nativeRegisteredFlag: Boolean = false

    val isNativeRegistered: Boolean
        get() = lock.withLock { nativeRegisteredFlag }

    internal fun markNativeRegistered() {
        lock.withLock {
            nativeRegisteredFlag = true
        }
    }

    fun register(suite: JestSuiteNode) {
        lock.withLock {
            if (registeredSuites.none { it === suite }) {
                registeredSuites.add(suite)
            }
        }
    }

    fun all(): List<JestSuiteNode> = lock.withLock {
        registeredSuites.toList()
    }

    fun remove(suite: JestSuiteNode): Boolean = lock.withLock {
        val iter = registeredSuites.iterator()
        while (iter.hasNext()) {
            if (iter.next() === suite) {
                iter.remove()
                return@withLock true
            }
        }
        false
    }

    fun clear() {
        lock.withLock {
            registeredSuites.clear()
        }
    }

    internal fun <T> withScope(node: JestSuiteNode, block: () -> T): T {
        lock.withLock {
            scopeStack.add(node)
        }
        try {
            return block()
        } finally {
            lock.withLock {
                if (scopeStack.isNotEmpty()) {
                    scopeStack.removeAt(scopeStack.size - 1)
                }
            }
        }
    }

    internal fun currentNodeOrNull(): JestSuiteNode? = lock.withLock {
        scopeStack.lastOrNull()
    }
}
