package com.nexustools.knode.events

/**
 * Controller that owns and triggers a [KNodeAbortSignal].
 */
class KNodeAbortController {
    val signal: KNodeAbortSignal = KNodeAbortSignal()

    fun abort(reason: Throwable? = null) {
        signal.triggerAbort(reason)
    }
}
