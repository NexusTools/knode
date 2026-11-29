package com.nexustools.knode.mail.imap

/**
 * Tagged IMAP4rev1/rev2 command (`<tag> [UID] <command> <args...>`).
 */
data class ImapCommand(
    val tag: String,
    val name: String,
    val arguments: List<String> = emptyList(),
    val uidPrefix: Boolean = false
) {
    val canonicalName: String = name.trim().uppercase()

    fun serialize(): String = buildString {
        append(tag)
        if (uidPrefix) append(" UID")
        append(' ').append(canonicalName)
        for (arg in arguments) {
            append(' ').append(arg)
        }
        append("\r\n")
    }
}
