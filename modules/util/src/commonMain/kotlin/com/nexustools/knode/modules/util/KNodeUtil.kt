package com.nexustools.knode.modules.util

import com.nexustools.knode.api.KNodeTextDecoder
import com.nexustools.knode.api.KNodeTextEncoder
import com.nexustools.knode.api.KNodeUtilModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess
import kotlin.reflect.KClass

/**
 * Built-in `node:util` module implementation providing formatting, deep inspection,
 * deep strict equality, `promisify`/`callbackify`, `parseArgs`, `TextEncoder`/`TextDecoder`,
 * deprecation wrappers, inheritance registration, and system error diagnostics.
 */
object KNodeUtil : KNodeUtilModule {
    private val deprecateLock = KNodePlatformLock()
    private val emittedDeprecations = hashSetOf<String>()
    private val inheritanceLock = KNodePlatformLock()
    private val superRegistry = mutableMapOf<KClass<*>, KClass<*>>()

    val types: UtilTypes
        get() = UtilTypes

    override fun format(format: String, vararg args: Any?): String =
        UtilInspector.format(format, *args)

    fun formatWithOptions(
        inspectOptions: KNodeUtilInspectOptions,
        format: String,
        vararg args: Any?
    ): String = UtilInspector.formatWithOptions(inspectOptions, format, *args)

    fun formatArguments(
        inspectOptions: KNodeUtilInspectOptions,
        vararg args: Any?
    ): String = UtilInspector.formatArguments(inspectOptions, args)

    override fun inspect(value: Any?, options: KNodeUtilInspectOptions): String =
        UtilInspector.inspect(value, options)

    override fun isDeepStrictEqual(val1: Any?, val2: Any?): Boolean =
        UtilDeepStrictEqual.isDeepStrictEqual(val1, val2)

    override fun getSystemErrorName(err: Int): String =
        UtilSystemErrors.getSystemErrorName(err)

    override fun getSystemErrorMap(): Map<Int, Pair<String, String>> =
        UtilSystemErrors.getSystemErrorMap()

    override fun createTextDecoder(
        label: String,
        fatal: Boolean,
        ignoreBOM: Boolean
    ): KNodeTextDecoder = TextDecoder(label, fatal, ignoreBOM)

    override fun createTextEncoder(): KNodeTextEncoder = TextEncoder()

    override fun stripVTControlCharacters(str: String): String =
        UtilInspector.stripVTControlCharacters(str)

    fun <R> promisify(fn: ((Throwable?, R) -> Unit) -> Unit): () -> KNodePromise<R> = {
        val resolvers = KNodePromise.withResolvers<R>()
        try {
            fn { err, value ->
                if (err != null) resolvers.reject(err) else resolvers.resolve(value)
            }
        } catch (t: Throwable) {
            resolvers.reject(t)
        }
        resolvers.promise
    }

    fun <A, R> promisify(fn: (A, (Throwable?, R) -> Unit) -> Unit): (A) -> KNodePromise<R> = { a ->
        val resolvers = KNodePromise.withResolvers<R>()
        try {
            fn(a) { err, value ->
                if (err != null) resolvers.reject(err) else resolvers.resolve(value)
            }
        } catch (t: Throwable) {
            resolvers.reject(t)
        }
        resolvers.promise
    }

    fun <A, B, R> promisify(fn: (A, B, (Throwable?, R) -> Unit) -> Unit): (A, B) -> KNodePromise<R> = { a, b ->
        val resolvers = KNodePromise.withResolvers<R>()
        try {
            fn(a, b) { err, value ->
                if (err != null) resolvers.reject(err) else resolvers.resolve(value)
            }
        } catch (t: Throwable) {
            resolvers.reject(t)
        }
        resolvers.promise
    }

    fun <R> callbackify(fn: () -> KNodePromise<R>): ((Throwable?, R?) -> Unit) -> Unit = { callback ->
        fn().then(
            onFulfilled = { value -> callback(null, value) },
            onRejected = { err -> callback(err, null) }
        )
    }

    fun <A, R> callbackify(fn: (A) -> KNodePromise<R>): (A, (Throwable?, R?) -> Unit) -> Unit = { a, callback ->
        fn(a).then(
            onFulfilled = { value -> callback(null, value) },
            onRejected = { err -> callback(err, null) }
        )
    }

    fun <A, B, R> callbackify(fn: (A, B) -> KNodePromise<R>): (A, B, (Throwable?, R?) -> Unit) -> Unit = { a, b, callback ->
        fn(a, b).then(
            onFulfilled = { value -> callback(null, value) },
            onRejected = { err -> callback(err, null) }
        )
    }

    fun <T> deprecate(
        fn: () -> T,
        message: String,
        code: String? = null
    ): () -> T = {
        emitDeprecationOnce(message, code)
        fn()
    }

    fun <A, T> deprecate(
        fn: (A) -> T,
        message: String,
        code: String? = null
    ): (A) -> T = { a ->
        emitDeprecationOnce(message, code)
        fn(a)
    }

    fun inherits(constructor: KClass<*>, superConstructor: KClass<*>) {
        inheritanceLock.withLock {
            superRegistry[constructor] = superConstructor
        }
    }

    fun getSuperClass(constructor: KClass<*>): KClass<*>? =
        inheritanceLock.withLock { superRegistry[constructor] }

    fun parseArgs(config: UtilParseArgsConfig): UtilParseArgsResult {
        val values = linkedMapOf<String, Any?>()
        val positionals = mutableListOf<String>()
        val tokenList = if (config.tokens) mutableListOf<UtilParseArgsToken>() else null

        val shortToLong = linkedMapOf<String, String>()
        for ((longName, opt) in config.options) {
            if (opt.type != "boolean" && opt.type != "string") {
                throw KNodeException(
                    message = "Invalid option type '${opt.type}' for '$longName'",
                    code = "ERR_INVALID_ARG_VALUE"
                )
            }
            val shortName = opt.short
            if (shortName != null) {
                if (shortName.length != 1) {
                    throw KNodeException(
                        message = "Option '$longName' short flag must be a single character, got '$shortName'",
                        code = "ERR_INVALID_ARG_VALUE"
                    )
                }
                shortToLong[shortName] = longName
            }
        }

        fun storeOption(name: String, rawName: String, value: Any?, index: Int, inlineValue: Boolean?) {
            val schema = config.options[name]
            if (schema?.multiple == true) {
                @Suppress("UNCHECKED_CAST")
                val list = (values[name] as? MutableList<Any?>) ?: mutableListOf<Any?>().also { values[name] = it }
                list.add(value)
            } else {
                values[name] = value
            }
            tokenList?.add(
                UtilParseArgsToken(
                    kind = "option",
                    index = index,
                    name = name,
                    rawName = rawName,
                    value = value,
                    inlineValue = inlineValue
                )
            )
        }

        val args = config.args
        var i = 0
        var terminated = false
        while (i < args.size) {
            val arg = args[i]
            if (terminated) {
                if (config.strict && !config.allowPositionals) {
                    throw KNodeException(
                        message = "Unexpected positional argument '$arg'",
                        code = "ERR_PARSE_ARGS_UNEXPECTED_POSITIONAL"
                    )
                }
                positionals.add(arg)
                tokenList?.add(UtilParseArgsToken(kind = "positional", index = i, value = arg))
                i++
                continue
            }

            if (arg == "--") {
                terminated = true
                tokenList?.add(UtilParseArgsToken(kind = "option-terminator", index = i))
                i++
                continue
            }

            if (arg.startsWith("--")) {
                val body = arg.substring(2)
                val eqIdx = body.indexOf('=')
                val rawOptionName = if (eqIdx >= 0) body.substring(0, eqIdx) else body
                val inlineVal = if (eqIdx >= 0) body.substring(eqIdx + 1) else null

                val isNegated = config.allowNegative && rawOptionName.startsWith("no-") && !config.options.containsKey(rawOptionName)
                val optionName = if (isNegated) rawOptionName.substring(3) else rawOptionName
                val schema = config.options[optionName]

                if (schema == null) {
                    if (config.strict) {
                        throw KNodeException(
                            message = "Unknown option '--$rawOptionName'",
                            code = "ERR_PARSE_ARGS_UNKNOWN_OPTION"
                        )
                    }
                    if (inlineVal != null) {
                        storeOption(optionName, "--$rawOptionName", inlineVal, i, inlineValue = true)
                    } else {
                        storeOption(optionName, "--$rawOptionName", !isNegated, i, inlineValue = false)
                    }
                    i++
                    continue
                }

                if (schema.type == "boolean") {
                    if (inlineVal != null && config.strict) {
                        throw KNodeException(
                            message = "Option '--$rawOptionName' does not take an argument",
                            code = "ERR_PARSE_ARGS_INVALID_OPTION_VALUE"
                        )
                    }
                    storeOption(optionName, "--$rawOptionName", !isNegated, i, inlineValue = inlineVal != null)
                    i++
                } else {
                    if (isNegated) {
                        throw KNodeException(
                            message = "Option '--$rawOptionName' cannot be negated because it is a string option",
                            code = "ERR_PARSE_ARGS_INVALID_OPTION_VALUE"
                        )
                    }
                    if (inlineVal != null) {
                        storeOption(optionName, "--$rawOptionName", inlineVal, i, inlineValue = true)
                        i++
                    } else {
                        if (i + 1 >= args.size) {
                            throw KNodeException(
                                message = "Option '--$optionName' argument is missing",
                                code = "ERR_PARSE_ARGS_INVALID_OPTION_VALUE"
                            )
                        }
                        val nextArg = args[i + 1]
                        storeOption(optionName, "--$optionName", nextArg, i, inlineValue = false)
                        i += 2
                    }
                }
                continue
            }

            if (arg.startsWith("-") && arg.length > 1) {
                val flags = arg.substring(1)
                var j = 0
                while (j < flags.length) {
                    val shortChar = flags[j].toString()
                    val longName = shortToLong[shortChar]
                    val schema = longName?.let { config.options[it] }
                    if (longName == null || schema == null) {
                        if (config.strict) {
                            throw KNodeException(
                                message = "Unknown option '-$shortChar'",
                                code = "ERR_PARSE_ARGS_UNKNOWN_OPTION"
                            )
                        }
                        storeOption(shortChar, "-$shortChar", true, i, inlineValue = false)
                        j++
                        continue
                    }
                    if (schema.type == "boolean") {
                        storeOption(longName, "-$shortChar", true, i, inlineValue = false)
                        j++
                    } else {
                        val remainder = flags.substring(j + 1)
                        if (remainder.isNotEmpty()) {
                            val valStr = if (remainder.startsWith("=")) remainder.substring(1) else remainder
                            storeOption(longName, "-$shortChar", valStr, i, inlineValue = true)
                            j = flags.length
                        } else {
                            if (i + 1 >= args.size) {
                                throw KNodeException(
                                    message = "Option '-$shortChar, --$longName' argument is missing",
                                    code = "ERR_PARSE_ARGS_INVALID_OPTION_VALUE"
                                )
                            }
                            val nextArg = args[i + 1]
                            storeOption(longName, "-$shortChar", nextArg, i, inlineValue = false)
                            i++
                            break
                        }
                    }
                }
                i++
                continue
            }

            if (config.strict && !config.allowPositionals) {
                throw KNodeException(
                    message = "Unexpected positional argument '$arg'",
                    code = "ERR_PARSE_ARGS_UNEXPECTED_POSITIONAL"
                )
            }
            positionals.add(arg)
            tokenList?.add(UtilParseArgsToken(kind = "positional", index = i, value = arg))
            i++
        }

        for ((name, opt) in config.options) {
            if (!values.containsKey(name) && opt.default != null) {
                values[name] = opt.default
            }
        }

        return UtilParseArgsResult(
            values = values,
            positionals = positionals,
            tokens = tokenList
        )
    }

    private fun emitDeprecationOnce(message: String, code: String?) {
        val key = "${code.orEmpty()}::$message"
        val shouldEmit = deprecateLock.withLock {
            emittedDeprecations.add(key)
        }
        if (shouldEmit) {
            val err = KNodeException(
                message = message,
                code = code ?: "DEP0000"
            )
            if (KNodeProcess.listenerCount("warning") > 0) {
                KNodeProcess.emit("warning", err)
            } else {
                val stderr = KNodeProcess.stderr
                if (stderr.isWritable) {
                    stderr.write(KNodeBuffer.from("[${err.code}] DeprecationWarning: $message\n"))
                }
            }
        }
    }
}
