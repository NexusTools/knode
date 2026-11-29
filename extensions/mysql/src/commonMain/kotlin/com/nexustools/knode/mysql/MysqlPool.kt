package com.nexustools.knode.mysql

import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Bounded, fair-FIFO connection pool over [MysqlConnection] supporting `maxConnections`,
 * bounded `queueLimit`, `acquireTimeoutMs`, idle connection eviction, `testOnBorrow`,
 * leased connection handles, convenience query helpers, and transaction blocks.
 */
open class MysqlPool(
    val options: MysqlConnectOptions = MysqlConnectOptions(),
    val eventLoop: KNodeEventLoop = KNodeEventLoop.current(),
    private val connectionFactory: (MysqlConnectOptions, KNodeEventLoop) -> MysqlConnection = { opts, loop ->
        MysqlConnection(opts, loop)
    }
) : KNodeEventEmitter() {
    /**
     * Exclusive lease of a pooled [MysqlConnection] that returns to the pool when [release] is called.
     */
    class Lease internal constructor(
        val connection: MysqlConnection,
        private val pool: MysqlPool
    ) {
        private val lock = KNodePlatformLock()
        private var releasedFlag = false

        val isReleased: Boolean get() = lock.withLock { releasedFlag }

        fun query(sql: String): KNodePromise<MysqlResultSet> = connection.query(sql)
        fun query(sql: String, params: List<Any?>): KNodePromise<MysqlResultSet> = connection.query(sql, params)
        suspend fun queryAwait(sql: String): MysqlResultSet = connection.queryAwait(sql)
        suspend fun queryAwait(sql: String, params: List<Any?>): MysqlResultSet = connection.queryAwait(sql, params)

        fun execute(sql: String, params: List<Any?> = emptyList()): KNodePromise<MysqlResultSet> =
            connection.execute(sql, params)

        suspend fun executeAwait(sql: String, params: List<Any?> = emptyList()): MysqlResultSet =
            connection.executeAwait(sql, params)

        fun release() {
            val first = lock.withLock {
                if (releasedFlag) false else {
                    releasedFlag = true
                    true
                }
            }
            if (first) pool.releaseConnection(connection)
        }
    }

    private data class IdleEntry(
        val connection: MysqlConnection,
        val idleSinceMs: Long,
        var evictionTimer: KNodeTimerHandle? = null
    )

    private class AcquireWaiter(
        val resolvers: KNodePromiseResolvers<MysqlConnection>,
        var timer: KNodeTimerHandle? = null
    )

    private val lock = KNodePlatformLock()
    private val idleQueue = ArrayDeque<IdleEntry>()
    private val activeConnectionsSet = linkedSetOf<MysqlConnection>()
    private val allPooledSet = linkedSetOf<MysqlConnection>()
    private val waitQueue = ArrayDeque<AcquireWaiter>()
    private var creatingCount = 0
    private var closedFlag = false

    val maxConnections: Int get() = options.maxConnections.coerceAtLeast(1)
    val queueLimit: Int get() = options.queueLimit
    val activeCount: Int get() = lock.withLock { activeConnectionsSet.size }
    val idleCount: Int get() = lock.withLock { idleQueue.size }
    val totalCount: Int get() = lock.withLock { activeConnectionsSet.size + idleQueue.size + creatingCount }
    val queuedCount: Int get() = lock.withLock { waitQueue.size }
    val isClosed: Boolean get() = lock.withLock { closedFlag }

    fun getConnection(): KNodePromise<MysqlConnection> {
        if (isClosed) {
            return KNodePromise.reject(MysqlException("MySQL connection pool is closed"), eventLoop)
        }

        val idleConn = lock.withLock {
            if (idleQueue.isNotEmpty()) {
                val entry = idleQueue.removeFirst()
                entry.evictionTimer?.cancel()
                activeConnectionsSet.add(entry.connection)
                entry.connection
            } else {
                null
            }
        }
        if (idleConn != null) {
            return verifyOrRecycleIdle(idleConn)
        }

        val shouldCreate = lock.withLock {
            val currentTotal = activeConnectionsSet.size + idleQueue.size + creatingCount
            if (currentTotal < maxConnections) {
                creatingCount++
                true
            } else {
                false
            }
        }
        if (shouldCreate) {
            return createFreshConnection()
        }

        val resolvers = KNodePromise.withResolvers<MysqlConnection>(eventLoop)
        val waiter = AcquireWaiter(resolvers)
        val rejectedLimit = lock.withLock {
            if (queueLimit > 0 && waitQueue.size >= queueLimit) {
                true
            } else {
                waitQueue.addLast(waiter)
                false
            }
        }
        if (rejectedLimit) {
            return KNodePromise.reject(
                MysqlException("MySQL pool wait queue limit ($queueLimit) exceeded"),
                eventLoop
            )
        }
        emit("enqueue", queuedCount)
        if (options.acquireTimeoutMs > 0L) {
            val timer = eventLoop.setTimeout(options.acquireTimeoutMs) {
                val removed = lock.withLock { waitQueue.remove(waiter) }
                if (removed) {
                    resolvers.reject(
                        MysqlException("Timed out acquiring connection from MySQL pool after ${options.acquireTimeoutMs}ms")
                    )
                }
            }
            timer.unref()
            waiter.timer = timer
        }
        return resolvers.promise
    }

    suspend fun getConnectionAwait(): MysqlConnection = getConnection().await()

    fun acquire(): KNodePromise<Lease> = getConnection().then { Lease(it, this) }

    suspend fun acquireAwait(): Lease = acquire().await()

    suspend fun <T> withConnection(block: suspend (MysqlConnection) -> T): T {
        val conn = getConnectionAwait()
        return try {
            block(conn)
        } finally {
            releaseConnection(conn)
        }
    }

    fun releaseConnection(connection: MysqlConnection) {
        var handoffWaiter: AcquireWaiter? = null
        var shouldDestroy = false

        lock.withLock {
            activeConnectionsSet.remove(connection)
            if (closedFlag || !connection.isConnected || !connection.isAuthenticated) {
                allPooledSet.remove(connection)
                shouldDestroy = true
            } else if (waitQueue.isNotEmpty()) {
                handoffWaiter = waitQueue.removeFirst()
                activeConnectionsSet.add(connection)
            } else {
                val entry = IdleEntry(connection, eventLoop.hook.currentTimeMillis())
                scheduleIdleEviction(entry)
                idleQueue.addLast(entry)
            }
        }

        if (shouldDestroy) {
            connection.destroy()
            pumpWaitQueue()
            return
        }

        val waiter = handoffWaiter
        if (waiter != null) {
            waiter.timer?.cancel()
            waiter.resolvers.resolve(connection)
        } else {
            emit("release", connection)
        }
    }

    fun query(sql: String): KNodePromise<MysqlResultSet> =
        getConnection().thenCompose { conn ->
            conn.query(sql).finallyDo { releaseConnection(conn) }
        }

    fun query(sql: String, params: List<Any?>): KNodePromise<MysqlResultSet> =
        getConnection().thenCompose { conn ->
            conn.query(sql, params).finallyDo { releaseConnection(conn) }
        }

    suspend fun queryAwait(sql: String): MysqlResultSet = withConnection { it.queryAwait(sql) }

    suspend fun queryAwait(sql: String, params: List<Any?>): MysqlResultSet =
        withConnection { it.queryAwait(sql, params) }

    fun execute(sql: String, params: List<Any?> = emptyList()): KNodePromise<MysqlResultSet> =
        getConnection().thenCompose { conn ->
            conn.execute(sql, params).finallyDo { releaseConnection(conn) }
        }

    suspend fun executeAwait(sql: String, params: List<Any?> = emptyList()): MysqlResultSet =
        withConnection { it.executeAwait(sql, params) }

    fun queryStream(sql: String): MysqlStreamingQuery {
        val outer = MysqlStreamingQuery(eventLoop, {}, {})
        getConnection().thenCompose { conn ->
            val inner = conn.queryStream(sql)
            val d1 = inner.onColumns { cols -> outer.dispatchColumns(cols) }
            val d2 = inner.onRow { row -> outer.dispatchRow(row) }
            val d3 = inner.onResult { rs -> outer.dispatchResult(rs) }
            inner.completion.then { rs ->
                d1.dispose(); d2.dispose(); d3.dispose()
                releaseConnection(conn)
                outer.dispatchComplete(rs)
            }.catchError { err ->
                d1.dispose(); d2.dispose(); d3.dispose()
                releaseConnection(conn)
                outer.dispatchError(err)
            }
        }.catchError { err ->
            outer.dispatchError(err)
        }
        return outer
    }

    suspend fun <T> transaction(block: suspend (MysqlTransaction) -> T): T =
        withConnection { conn -> conn.transaction(block) }

    fun end(): KNodePromise<Unit> {
        val (toClose, waiters) = lock.withLock {
            closedFlag = true
            while (idleQueue.isNotEmpty()) {
                val e = idleQueue.removeFirst()
                e.evictionTimer?.cancel()
            }
            val copiedClose = allPooledSet.toList()
            allPooledSet.clear()
            activeConnectionsSet.clear()
            val copiedWaiters = waitQueue.toList()
            waitQueue.clear()
            copiedClose to copiedWaiters
        }
        for (w in waiters) {
            w.timer?.cancel()
            w.resolvers.reject(MysqlException("MySQL connection pool closed"))
        }
        return if (toClose.isEmpty()) {
            KNodePromise.resolve(Unit, eventLoop)
        } else {
            KNodePromise.all(toClose.map { it.end() }, eventLoop).then { Unit }
        }
    }

    suspend fun endAwait(): Unit = end().await()

    private fun verifyOrRecycleIdle(conn: MysqlConnection): KNodePromise<MysqlConnection> {
        if (!conn.isConnected || !conn.isAuthenticated) {
            removeBrokenConnection(conn)
            return getConnection()
        }
        if (!options.testOnBorrow) {
            return KNodePromise.resolve(conn, eventLoop)
        }
        return conn.ping().then { conn }.catchCompose {
            removeBrokenConnection(conn)
            getConnection()
        }
    }

    private fun createFreshConnection(): KNodePromise<MysqlConnection> {
        val conn = connectionFactory(options, eventLoop)
        conn.onClose {
            onConnectionDropped(conn)
        }
        return conn.connect().then { connected ->
            lock.withLock {
                creatingCount = (creatingCount - 1).coerceAtLeast(0)
                if (!closedFlag) {
                    allPooledSet.add(connected)
                    activeConnectionsSet.add(connected)
                }
            }
            if (closedFlag) {
                connected.destroy()
                throw MysqlException("MySQL connection pool closed during connect")
            }
            emit("connection", connected)
            connected
        }.catchCompose { err ->
            lock.withLock {
                creatingCount = (creatingCount - 1).coerceAtLeast(0)
                allPooledSet.remove(conn)
                activeConnectionsSet.remove(conn)
            }
            pumpWaitQueue()
            KNodePromise.reject(err, eventLoop)
        }
    }

    private fun removeBrokenConnection(conn: MysqlConnection) {
        lock.withLock {
            activeConnectionsSet.remove(conn)
            allPooledSet.remove(conn)
        }
        conn.destroy()
    }

    private fun onConnectionDropped(conn: MysqlConnection) {
        lock.withLock {
            activeConnectionsSet.remove(conn)
            allPooledSet.remove(conn)
            val iter = idleQueue.iterator()
            while (iter.hasNext()) {
                val e = iter.next()
                if (e.connection === conn) {
                    e.evictionTimer?.cancel()
                    iter.remove()
                }
            }
        }
        pumpWaitQueue()
    }

    private fun pumpWaitQueue() {
        while (true) {
            val nextWaiter = lock.withLock {
                if (closedFlag || waitQueue.isEmpty()) return@withLock null
                val currentTotal = activeConnectionsSet.size + idleQueue.size + creatingCount
                when {
                    idleQueue.isNotEmpty() -> {
                        val entry = idleQueue.removeFirst()
                        entry.evictionTimer?.cancel()
                        activeConnectionsSet.add(entry.connection)
                        val w = waitQueue.removeFirst()
                        w to entry.connection
                    }
                    currentTotal < maxConnections -> {
                        creatingCount++
                        val w = waitQueue.removeFirst()
                        w to null
                    }
                    else -> null
                }
            } ?: break

            val (waiter, idleConn) = nextWaiter
            if (idleConn != null) {
                verifyOrRecycleIdle(idleConn).then { verified ->
                    waiter.timer?.cancel()
                    waiter.resolvers.resolve(verified)
                }.catchError { err ->
                    waiter.timer?.cancel()
                    waiter.resolvers.reject(err)
                }
            } else {
                createFreshConnection().then { created ->
                    waiter.timer?.cancel()
                    waiter.resolvers.resolve(created)
                }.catchError { err ->
                    waiter.timer?.cancel()
                    waiter.resolvers.reject(err)
                }
            }
        }
    }

    private fun scheduleIdleEviction(entry: IdleEntry) {
        if (options.idleTimeoutMs <= 0L) return
        val timer = eventLoop.setTimeout(options.idleTimeoutMs) {
            val evictConn = lock.withLock {
                if (idleQueue.size <= options.minIdle) {
                    null
                } else if (idleQueue.remove(entry)) {
                    allPooledSet.remove(entry.connection)
                    entry.connection
                } else {
                    null
                }
            }
            evictConn?.end()
        }
        timer.unref()
        entry.evictionTimer = timer
    }
}
