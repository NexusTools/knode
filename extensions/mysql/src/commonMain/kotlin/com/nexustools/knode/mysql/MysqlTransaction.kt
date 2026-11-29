package com.nexustools.knode.mysql

import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Explicit SQL transaction scope created by [MysqlConnection.beginTransaction], supporting
 * savepoints, parameterized queries, prepared statements, commit, and rollback.
 */
class MysqlTransaction internal constructor(
    val connection: MysqlConnection
) {
    private val lock = KNodePlatformLock()
    private var committedFlag = false
    private var rolledBackFlag = false

    val isCommitted: Boolean
        get() = lock.withLock { committedFlag }

    val isRolledBack: Boolean
        get() = lock.withLock { rolledBackFlag }

    val isActive: Boolean
        get() = lock.withLock { !committedFlag && !rolledBackFlag }

    fun query(sql: String): KNodePromise<MysqlResultSet> = ensureActivePromise {
        connection.query(sql)
    }

    fun query(sql: String, params: List<Any?>): KNodePromise<MysqlResultSet> = ensureActivePromise {
        connection.query(sql, params)
    }

    suspend fun queryAwait(sql: String): MysqlResultSet = query(sql).await()

    suspend fun queryAwait(sql: String, params: List<Any?>): MysqlResultSet = query(sql, params).await()

    fun execute(sql: String, params: List<Any?> = emptyList()): KNodePromise<MysqlResultSet> = ensureActivePromise {
        connection.execute(sql, params)
    }

    suspend fun executeAwait(sql: String, params: List<Any?> = emptyList()): MysqlResultSet =
        execute(sql, params).await()

    fun prepare(sql: String): KNodePromise<MysqlPreparedStatement> = ensureActivePromise {
        connection.prepare(sql)
    }

    suspend fun prepareAwait(sql: String): MysqlPreparedStatement = prepare(sql).await()

    fun savepoint(name: String): KNodePromise<Unit> = ensureActivePromise {
        val safe = connection.escapeIdentifier(name)
        connection.query("SAVEPOINT $safe").then { Unit }
    }

    suspend fun savepointAwait(name: String): Unit = savepoint(name).await()

    fun rollbackTo(name: String): KNodePromise<Unit> = ensureActivePromise {
        val safe = connection.escapeIdentifier(name)
        connection.query("ROLLBACK TO SAVEPOINT $safe").then { Unit }
    }

    suspend fun rollbackToAwait(name: String): Unit = rollbackTo(name).await()

    fun releaseSavepoint(name: String): KNodePromise<Unit> = ensureActivePromise {
        val safe = connection.escapeIdentifier(name)
        connection.query("RELEASE SAVEPOINT $safe").then { Unit }
    }

    suspend fun releaseSavepointAwait(name: String): Unit = releaseSavepoint(name).await()

    fun commit(): KNodePromise<Unit> {
        val canCommit = lock.withLock {
            if (committedFlag || rolledBackFlag) false else {
                committedFlag = true
                true
            }
        }
        if (!canCommit) {
            return KNodePromise.reject(MysqlException("Transaction is already finished"), connection.eventLoop)
        }
        return connection.commit()
    }

    suspend fun commitAwait(): Unit = commit().await()

    fun rollback(): KNodePromise<Unit> {
        val canRollback = lock.withLock {
            if (committedFlag || rolledBackFlag) false else {
                rolledBackFlag = true
                true
            }
        }
        if (!canRollback) {
            return KNodePromise.resolve(Unit, connection.eventLoop)
        }
        return connection.rollback()
    }

    suspend fun rollbackAwait(): Unit = rollback().await()

    private fun <T> ensureActivePromise(block: () -> KNodePromise<T>): KNodePromise<T> {
        if (!isActive) {
            return KNodePromise.reject(MysqlException("MySQL transaction is no longer active"), connection.eventLoop)
        }
        return block()
    }
}
