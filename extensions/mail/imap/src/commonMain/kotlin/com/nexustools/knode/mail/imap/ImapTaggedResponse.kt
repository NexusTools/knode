package com.nexustools.knode.mail.imap

/**
 * Tagged IMAP completion response carrying collected untagged response lines and literals.
 */
data class ImapTaggedResponse(
    val tag: String,
    val status: String,
    val responseCode: String? = null,
    val text: String = "",
    val untaggedLines: List<String> = emptyList(),
    val literals: List<ByteArray> = emptyList()
) {
    val isOk: Boolean get() = status.equals("OK", ignoreCase = true)
    val isNo: Boolean get() = status.equals("NO", ignoreCase = true)
    val isBad: Boolean get() = status.equals("BAD", ignoreCase = true)
}
