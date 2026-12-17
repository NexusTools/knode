package com.nexustools.knode.modules.util

import com.nexustools.knode.api.KNodeUtilModule
import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.promise.KNodePromise
import kotlin.reflect.KClass

/**
 * Native/JVM `node:util` implementation backed by [DefaultUtilModule].
 */
actual object KNodeUtil : KNodeUtilModule by DefaultUtilModule {
    actual val types: UtilTypes
        get() = UtilTypes

    actual fun formatWithOptions(
        inspectOptions: KNodeUtilInspectOptions,
        format: String,
        vararg args: Any?
    ): String = DefaultUtilModule.formatWithOptions(inspectOptions, format, *args)

    actual fun formatArguments(
        inspectOptions: KNodeUtilInspectOptions,
        vararg args: Any?
    ): String = DefaultUtilModule.formatArguments(inspectOptions, *args)

    actual fun <R> promisify(fn: ((Throwable?, R) -> Unit) -> Unit): () -> KNodePromise<R> =
        DefaultUtilModule.promisify(fn)

    actual fun <A, R> promisify(fn: (A, (Throwable?, R) -> Unit) -> Unit): (A) -> KNodePromise<R> =
        DefaultUtilModule.promisify(fn)

    actual fun <A, B, R> promisify(fn: (A, B, (Throwable?, R) -> Unit) -> Unit): (A, B) -> KNodePromise<R> =
        DefaultUtilModule.promisify(fn)

    actual fun <R> callbackify(fn: () -> KNodePromise<R>): ((Throwable?, R?) -> Unit) -> Unit =
        DefaultUtilModule.callbackify(fn)

    actual fun <A, R> callbackify(fn: (A) -> KNodePromise<R>): (A, (Throwable?, R?) -> Unit) -> Unit =
        DefaultUtilModule.callbackify(fn)

    actual fun <A, B, R> callbackify(fn: (A, B) -> KNodePromise<R>): (A, B, (Throwable?, R?) -> Unit) -> Unit =
        DefaultUtilModule.callbackify(fn)

    actual fun <T> deprecate(
        fn: () -> T,
        message: String,
        code: String?
    ): () -> T = DefaultUtilModule.deprecate(fn, message, code)

    actual fun <A, T> deprecate(
        fn: (A) -> T,
        message: String,
        code: String?
    ): (A) -> T = DefaultUtilModule.deprecate(fn, message, code)

    actual fun inherits(constructor: KClass<*>, superConstructor: KClass<*>) =
        DefaultUtilModule.inherits(constructor, superConstructor)

    actual fun getSuperClass(constructor: KClass<*>): KClass<*>? =
        DefaultUtilModule.getSuperClass(constructor)

    actual fun parseArgs(config: UtilParseArgsConfig): UtilParseArgsResult =
        DefaultUtilModule.parseArgs(config)
}
