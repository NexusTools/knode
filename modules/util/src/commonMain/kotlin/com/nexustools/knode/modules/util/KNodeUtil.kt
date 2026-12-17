package com.nexustools.knode.modules.util

import com.nexustools.knode.api.KNodeUtilModule
import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.promise.KNodePromise
import kotlin.reflect.KClass

/**
 * Built-in `node:util` module implementation providing formatting, deep inspection,
 * deep strict equality, `promisify`/`callbackify`, `parseArgs`, `TextEncoder`/`TextDecoder`,
 * deprecation wrappers, inheritance registration, and system error diagnostics.
 */
expect object KNodeUtil : KNodeUtilModule {
    val types: UtilTypes

    fun formatWithOptions(
        inspectOptions: KNodeUtilInspectOptions,
        format: String,
        vararg args: Any?
    ): String

    fun formatArguments(
        inspectOptions: KNodeUtilInspectOptions,
        vararg args: Any?
    ): String

    fun <R> promisify(fn: ((Throwable?, R) -> Unit) -> Unit): () -> KNodePromise<R>
    fun <A, R> promisify(fn: (A, (Throwable?, R) -> Unit) -> Unit): (A) -> KNodePromise<R>
    fun <A, B, R> promisify(fn: (A, B, (Throwable?, R) -> Unit) -> Unit): (A, B) -> KNodePromise<R>

    fun <R> callbackify(fn: () -> KNodePromise<R>): ((Throwable?, R?) -> Unit) -> Unit
    fun <A, R> callbackify(fn: (A) -> KNodePromise<R>): (A, (Throwable?, R?) -> Unit) -> Unit
    fun <A, B, R> callbackify(fn: (A, B) -> KNodePromise<R>): (A, B, (Throwable?, R?) -> Unit) -> Unit

    fun <T> deprecate(
        fn: () -> T,
        message: String,
        code: String? = null
    ): () -> T

    fun <A, T> deprecate(
        fn: (A) -> T,
        message: String,
        code: String? = null
    ): (A) -> T

    fun inherits(constructor: KClass<*>, superConstructor: KClass<*>)
    fun getSuperClass(constructor: KClass<*>): KClass<*>?
    fun parseArgs(config: UtilParseArgsConfig): UtilParseArgsResult
}
