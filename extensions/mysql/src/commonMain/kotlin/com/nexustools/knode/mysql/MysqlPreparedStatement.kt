package com.nexustools.knode.mysql

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Server-side prepared statement created via [MysqlConnection.prepare] (`COM_STMT_PREPARE`),
 * executing binary-protocol `COM_STMT_EXECUTE` queries with typed parameters and binary ResultSet decoding.
 */
class MysqlPreparedStatement internal constructor(
    private val connection: MysqlConnection,
    val statementId: Int,
    val sql: String,
    val parameters: List<MysqlColumnDefinition>,
    val columns: List<MysqlColumnDefinition>,
    private val eventLoop: KNodeEventLoop
) {
    private val lock = KNodePlatformLock()
    private var closedFlag = false

    val isClosed: Boolean
        get() = lock.withLock { closedFlag }

    fun execute(params: List<Any?> = emptyList()): KNodePromise<MysqlResultSet> {
        if (isClosed) {
            return KNodePromise.reject(MysqlException("Prepared statement #$statementId is already closed"), eventLoop)
        }
        return connection.executePreparedStatement(statementId, params)
    }

    fun execute(vararg params: Any?): KNodePromise<MysqlResultSet> = execute(params.toList())

    suspend fun executeAwait(params: List<Any?> = emptyList()): MysqlResultSet = execute(params).await()

    suspend fun executeAwait(vararg params: Any?): MysqlResultSet = execute(params.toList()).await()

    fun executeStream(params: List<Any?> = emptyList()): MysqlStreamingQuery {
        if (isClosed) {
            val stream = MysqlStreamingQuery(eventLoop, {}, {})
            eventLoop.enqueuePendingCallback {
                stream.dispatchError(MysqlException("Prepared statement #$statementId is already closed"))
            }
            return stream
        }
        return connection.executePreparedStream(statementId, params)
    }

    fun reset(): KNodePromise<Unit> {
        if (isClosed) {
            return KNodePromise.reject(MysqlException("Prepared statement #$statementId is already closed"), eventLoop)
        }
        return connection.resetPreparedStatement(statementId)
    }

    suspend fun resetAwait(): Unit = reset().await()

    fun close(): KNodePromise<Unit> {
        val shouldClose = lock.withLock {
            if (closedFlag) false else {
                closedFlag = true
                true
            }
        }
        if (!shouldClose) return KNodePromise.resolve(Unit, eventLoop)
        return connection.closePreparedStatement(statementId)
    }

    suspend fun closeAwait(): Unit = close().await()
}
