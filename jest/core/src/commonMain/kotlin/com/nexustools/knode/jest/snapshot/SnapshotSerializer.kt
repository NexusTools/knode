package com.nexustools.knode.jest.snapshot

/**
 * Pluggable snapshot serializer queried by [PrettyFormat] and [SnapshotManager].
 */
interface SnapshotSerializer {
    fun test(value: Any?): Boolean
    fun print(value: Any?, serialize: (Any?, Int) -> String, indent: Int): String
}
