package com.nexustools.knode.socketio.client

import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.socketio.common.SioPromiseSupport

/**
 * Fluent modifier builder for `socket.volatile()` and `socket.timeout(ms)` emit operations.
 */
class SocketIoEmitBuilder internal constructor(
    private val socket: SocketIoClientSocket,
    private val volatileFlag: Boolean = false,
    private val timeoutMs: Long? = null
) {
    fun volatile(): SocketIoEmitBuilder =
        SocketIoEmitBuilder(socket = socket, volatileFlag = true, timeoutMs = timeoutMs)

    fun timeout(ms: Long): SocketIoEmitBuilder =
        SocketIoEmitBuilder(socket = socket, volatileFlag = volatileFlag, timeoutMs = ms.coerceAtLeast(0L))

    fun emit(event: String, vararg args: Any?): Boolean =
        socket.emitInternal(event = event, args = args.toList(), volatileFlag = volatileFlag)

    fun emitWithAck(
        event: String,
        vararg args: Any?,
        callback: (error: Throwable?, responseArgs: List<Any?>) -> Unit
    ) {
        val promise = emitWithAckPromise(event, *args)
        promise.then(
            onFulfilled = { res -> callback(null, res) },
            onRejected = { err -> callback(err, emptyList()) }
        )
    }

    fun emitWithAckPromise(event: String, vararg args: Any?): KNodePromise<List<Any?>> =
        socket.emitWithAckInternal(
            event = event,
            args = args.toList(),
            volatileFlag = volatileFlag,
            timeoutMs = timeoutMs
        )

    suspend fun emitWithAckAwait(event: String, vararg args: Any?): List<Any?> =
        SioPromiseSupport.await(emitWithAckPromise(event, *args))
}
