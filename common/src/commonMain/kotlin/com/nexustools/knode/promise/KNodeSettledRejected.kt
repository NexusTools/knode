package com.nexustools.knode.promise

/**
 * Rejected entry returned by [KNodePromise.allSettled].
 */
data class KNodeSettledRejected(
    val reason: Throwable
) : KNodeSettledResult<Nothing> {
    override val status: String
        get() = "rejected"
}
