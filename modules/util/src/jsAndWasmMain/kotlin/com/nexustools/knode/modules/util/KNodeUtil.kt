package com.nexustools.knode.modules.util

import com.nexustools.knode.api.KNodeTextDecoder
import com.nexustools.knode.api.KNodeTextEncoder
import com.nexustools.knode.api.KNodeUtilModule
import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.reflect.KClass

/**
 * JS/Wasm `node:util` entry point delegating to the registered Node.js or Web
 * implementation when installed, falling back to [DefaultUtilModule].
 */
actual object KNodeUtil : KNodeUtilModule {
    actual val types: UtilTypes
        get() = UtilTypes

    private fun target(): KNodeUtilModule {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.UTIL)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.UTIL)
        return if (loaded != null && loaded !== this) {
            loaded as KNodeUtilModule
        } else {
            DefaultUtilModule
        }
    }

    override fun format(format: String, vararg args: Any?): String =
        target().format(format, *args)

    actual fun formatWithOptions(
        inspectOptions: KNodeUtilInspectOptions,
        format: String,
        vararg args: Any?
    ): String = DefaultUtilModule.formatWithOptions(inspectOptions, format, *args)

    actual fun formatArguments(
        inspectOptions: KNodeUtilInspectOptions,
        vararg args: Any?
    ): String = DefaultUtilModule.formatArguments(inspectOptions, *args)

    override fun inspect(value: Any?, options: KNodeUtilInspectOptions): String =
        target().inspect(value, options)

    override fun isDeepStrictEqual(val1: Any?, val2: Any?): Boolean =
        target().isDeepStrictEqual(val1, val2)

    override fun getSystemErrorName(err: Int): String =
        target().getSystemErrorName(err)

    override fun getSystemErrorMap(): Map<Int, Pair<String, String>> =
        target().getSystemErrorMap()

    override fun createTextDecoder(
        label: String,
        fatal: Boolean,
        ignoreBOM: Boolean
    ): KNodeTextDecoder = target().createTextDecoder(label, fatal, ignoreBOM)

    override fun createTextEncoder(): KNodeTextEncoder =
        target().createTextEncoder()

    override fun stripVTControlCharacters(str: String): String =
        target().stripVTControlCharacters(str)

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
