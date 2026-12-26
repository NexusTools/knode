package com.nexustools.knode.nulllogger

/**
 * [NullLoggerBackend] forwarding log events sequentially to each delegate in [backends].
 */
class CompositeLoggerBackend(
    private val backends: List<NullLoggerBackend>
) : NullLoggerBackend {
    constructor(vararg backends: NullLoggerBackend) : this(backends.toList())

    override val id: String = ID
    override val supportsColors: Boolean
        get() = backends.any { it.supportsColors }

    override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
        for (backend in backends) {
            backend.log(level, scopes, messages)
        }
    }

    companion object {
        const val ID: String = "composite"
    }
}
