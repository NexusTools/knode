package com.nexustools.knode.mail.imap

/**
 * Structured RFC 3501 IMAP `SEARCH` / `UID SEARCH` criteria AST and wire serializer.
 */
sealed class ImapSearchCriteria {
    data object All : ImapSearchCriteria()
    data object Unseen : ImapSearchCriteria()
    data object Seen : ImapSearchCriteria()
    data object Flagged : ImapSearchCriteria()
    data object Unflagged : ImapSearchCriteria()
    data object Deleted : ImapSearchCriteria()
    data object Undeleted : ImapSearchCriteria()
    data object Draft : ImapSearchCriteria()
    data object Recent : ImapSearchCriteria()
    data object New : ImapSearchCriteria()
    data object Old : ImapSearchCriteria()
    data class From(val value: String) : ImapSearchCriteria()
    data class To(val value: String) : ImapSearchCriteria()
    data class Cc(val value: String) : ImapSearchCriteria()
    data class Subject(val value: String) : ImapSearchCriteria()
    data class Body(val value: String) : ImapSearchCriteria()
    data class Text(val value: String) : ImapSearchCriteria()
    data class Header(val field: String, val value: String) : ImapSearchCriteria()
    data class Larger(val size: Long) : ImapSearchCriteria()
    data class Smaller(val size: Long) : ImapSearchCriteria()
    data class Uid(val sequenceSet: String) : ImapSearchCriteria()
    data class Not(val inner: ImapSearchCriteria) : ImapSearchCriteria()
    data class Or(val left: ImapSearchCriteria, val right: ImapSearchCriteria) : ImapSearchCriteria()
    data class And(val terms: List<ImapSearchCriteria>) : ImapSearchCriteria()
    data class Raw(val expression: String) : ImapSearchCriteria()

    fun toImapString(): String = when (this) {
        All -> "ALL"
        Unseen -> "UNSEEN"
        Seen -> "SEEN"
        Flagged -> "FLAGGED"
        Unflagged -> "UNFLAGGED"
        Deleted -> "DELETED"
        Undeleted -> "UNDELETED"
        Draft -> "DRAFT"
        Recent -> "RECENT"
        New -> "NEW"
        Old -> "OLD"
        is From -> "FROM ${quoteIfNeeded(value)}"
        is To -> "TO ${quoteIfNeeded(value)}"
        is Cc -> "CC ${quoteIfNeeded(value)}"
        is Subject -> "SUBJECT ${quoteIfNeeded(value)}"
        is Body -> "BODY ${quoteIfNeeded(value)}"
        is Text -> "TEXT ${quoteIfNeeded(value)}"
        is Header -> "HEADER ${quoteIfNeeded(field)} ${quoteIfNeeded(value)}"
        is Larger -> "LARGER $size"
        is Smaller -> "SMALLER $size"
        is Uid -> "UID $sequenceSet"
        is Not -> "NOT (${inner.toImapString()})"
        is Or -> "OR (${left.toImapString()}) (${right.toImapString()})"
        is And -> if (terms.isEmpty()) "ALL" else terms.joinToString(" ") { it.toImapString() }
        is Raw -> expression
    }

    companion object {
        private fun quoteIfNeeded(v: String): String {
            val escaped = v.replace("\\", "\\\\").replace("\"", "\\\"")
            return "\"$escaped\""
        }
    }
}
