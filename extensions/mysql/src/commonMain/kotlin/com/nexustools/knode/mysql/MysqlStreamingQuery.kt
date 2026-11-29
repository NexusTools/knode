package com.nexustools.knode.mysql

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Row-by-row streaming handle for MySQL `COM_QUERY` and `COM_STMT_EXECUTE` results with
 * backpressure (`pause` / `resume`), typed [MysqlRow] event listeners, Kotlin [Flow], and
 * NDJSON [KNodeReadable] projection.
 */
open class MysqlStreamingQuery internal constructor(
    private val eventLoop: KNodeEventLoop,
    private val onPauseTransport: () -> Unit,
    private val onResumeTransport: () -> Unit
) : KNodeEventEmitter() {
    private class NdjsonReadable(
        private val onPauseReq: () -> Unit,
        private val onResumeReq: () -> Unit
    ) : Readable(KNodeStreamOptions(autoDestroy = true)) {
        fun emitLine(jsonLine: String) {
            val ok = push(KNodeBuffer.from(jsonLine, KNodeBufferEncoding.UTF8))
            if (!ok) onPauseReq()
        }

        override fun constructRead(size: Int) {
            onResumeReq()
        }

        fun finish() {
            push(null)
        }

        fun fail(err: Throwable) {
            destroy(err)
        }
    }

    private val lock = KNodePlatformLock()
    private val completionResolvers: KNodePromiseResolvers<MysqlResultSet> =
        KNodePromise.withResolvers(eventLoop)
    private var pausedFlag = false
    private var settled = false
    private var attachedReadable: NdjsonReadable? = null

    val isPaused: Boolean
        get() = lock.withLock { pausedFlag }

    val completion: KNodePromise<MysqlResultSet>
        get() = completionResolvers.promise

    suspend fun awaitCompletion(): MysqlResultSet = completion.await()

    fun pause(): MysqlStreamingQuery {
        lock.withLock { pausedFlag = true }
        onPauseTransport()
        emit("pause")
        return this
    }

    fun resume(): MysqlStreamingQuery {
        lock.withLock { pausedFlag = false }
        onResumeTransport()
        emit("resume")
        return this
    }

    fun onColumns(listener: (List<MysqlColumnDefinition>) -> Unit): KNodeDisposable =
        subscribe("columns", KNodeEventListener { args ->
            @Suppress("UNCHECKED_CAST")
            val cols = args.firstOrNull() as? List<MysqlColumnDefinition> ?: return@KNodeEventListener
            listener(cols)
        })

    fun onRow(listener: (MysqlRow) -> Unit): KNodeDisposable =
        subscribe("row", KNodeEventListener { args ->
            val row = args.firstOrNull() as? MysqlRow ?: return@KNodeEventListener
            listener(row)
        })

    fun onResult(listener: (MysqlResultSet) -> Unit): KNodeDisposable =
        subscribe("result", KNodeEventListener { args ->
            val rs = args.firstOrNull() as? MysqlResultSet ?: return@KNodeEventListener
            listener(rs)
        })

    fun onEnd(listener: () -> Unit): KNodeDisposable =
        subscribe("end", KNodeEventListener { listener() })

    fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    fun toNdjsonReadable(): KNodeReadable {
        val stream = NdjsonReadable(
            onPauseReq = { pause() },
            onResumeReq = { resume() }
        )
        lock.withLock { attachedReadable = stream }
        return stream
    }

    fun asFlow(): Flow<MysqlRow> = callbackFlow {
        val dRow = onRow { row ->
            val res = trySend(row)
            if (res.isFailure) pause()
        }
        val dEnd = onEnd { close() }
        val dErr = onError { err -> close(err) }
        awaitClose {
            dRow.dispose()
            dEnd.dispose()
            dErr.dispose()
        }
    }

    internal fun dispatchColumns(columns: List<MysqlColumnDefinition>) {
        emit("columns", columns)
    }

    internal fun dispatchRow(row: MysqlRow) {
        emit("row", row)
        val r = lock.withLock { attachedReadable }
        if (r != null) {
            r.emitLine(rowToJsonLine(row))
        }
    }

    internal fun dispatchResult(result: MysqlResultSet) {
        emit("result", result)
    }

    internal fun dispatchComplete(finalResult: MysqlResultSet) {
        val first = lock.withLock {
            if (settled) false else {
                settled = true
                true
            }
        }
        if (!first) return
        lock.withLock { attachedReadable }?.finish()
        emit("end")
        completionResolvers.resolve(finalResult)
    }

    internal fun dispatchError(err: Throwable) {
        val first = lock.withLock {
            if (settled) false else {
                settled = true
                true
            }
        }
        if (!first) return
        lock.withLock { attachedReadable }?.fail(err)
        emit("error", err)
        completionResolvers.reject(err)
    }

    private fun rowToJsonLine(row: MysqlRow): String {
        val sb = StringBuilder("{")
        val cols = row.columns
        for (i in cols.indices) {
            if (i > 0) sb.append(',')
            appendJsonString(sb, cols[i].name)
            sb.append(':')
            when (val v = row.values.getOrNull(i)) {
                null -> sb.append("null")
                is Boolean -> sb.append(v)
                is Number -> sb.append(v.toString())
                is ByteArray -> appendJsonString(sb, KNodeBuffer.wrap(v).toString(KNodeBufferEncoding.BASE64))
                else -> appendJsonString(sb, v.toString())
            }
        }
        sb.append("}\n")
        return sb.toString()
    }

    private fun appendJsonString(sb: StringBuilder, text: String) {
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
    }
}
