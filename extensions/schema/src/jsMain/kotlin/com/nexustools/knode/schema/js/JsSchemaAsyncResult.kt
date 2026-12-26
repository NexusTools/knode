@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaAsyncResult
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsStatic
import kotlin.js.Promise

@JsExport
@JsName("SchemaAsyncResult")
class JsSchemaAsyncResult @JsExport.Ignore constructor(
    @JsExport.Ignore
    val raw: SchemaAsyncResult<Any?>
) {
    val isSettled: Boolean get() = raw.isSettled
    val isSuccess: Boolean get() = raw.isSuccess
    val isFailure: Boolean get() = raw.isFailure

    fun getOrNull(): dynamic = kotlinToJs(raw.getOrNull())

    fun exceptionOrNull(): Throwable? = raw.exceptionOrNull()

    fun onComplete(
        onSuccess: (dynamic) -> Unit,
        onFailure: ((Throwable) -> Unit)? = null
    ): JsSchemaAsyncResult {
        raw.onComplete(
            onSuccess = { value -> onSuccess(kotlinToJs(value)) },
            onFailure = { err -> onFailure?.invoke(err) }
        )
        return this
    }

    fun onSuccess(callback: (dynamic) -> Unit): JsSchemaAsyncResult {
        raw.onSuccess { value -> callback(kotlinToJs(value)) }
        return this
    }

    fun onFailure(callback: (Throwable) -> Unit): JsSchemaAsyncResult {
        raw.onFailure(callback)
        return this
    }

    fun map(transform: (dynamic) -> dynamic): JsSchemaAsyncResult =
        JsSchemaAsyncResult(raw.map { value -> jsToKotlinAny(transform(kotlinToJs(value))) })

    fun toPromise(): Promise<dynamic> = Promise { resolve, reject ->
        raw.onComplete(
            onSuccess = { value -> resolve(kotlinToJs(value)) },
            onFailure = { err -> reject(err) }
        )
    }

    companion object {
        @JsStatic
        fun resolved(value: dynamic): JsSchemaAsyncResult =
            JsSchemaAsyncResult(SchemaAsyncResult.resolved(jsToKotlinAny(value)))

        @JsStatic
        fun failed(message: String): JsSchemaAsyncResult =
            JsSchemaAsyncResult(SchemaAsyncResult.failed(message))

        @JsStatic
        fun async(
            executor: (accept: (dynamic) -> Unit, reject: (Throwable) -> Unit) -> Unit
        ): JsSchemaAsyncResult = JsSchemaAsyncResult(
            SchemaAsyncResult.async { accept, reject ->
                executor(
                    { value -> accept(jsToKotlinAny(value)) },
                    { err -> reject(err) }
                )
            }
        )

        @JsStatic
        fun fromPromise(promise: Promise<dynamic>): JsSchemaAsyncResult = async { accept, reject ->
            promise.then<Unit>(
                onFulfilled = { value -> accept(value) },
                onRejected = { err -> reject(err) }
            )
        }
    }
}
