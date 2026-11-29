package com.nexustools.knode.mail.common

/**
 * High-level RFC 5322 / MIME email message model with fluent [Builder].
 */
data class MailMessage(
    val from: MailAddress? = null,
    val to: List<MailAddress> = emptyList(),
    val cc: List<MailAddress> = emptyList(),
    val bcc: List<MailAddress> = emptyList(),
    val replyTo: MailAddress? = null,
    val subject: String = "",
    val messageId: String? = null,
    val date: String? = null,
    val inReplyTo: String? = null,
    val references: List<String> = emptyList(),
    val textBody: String? = null,
    val htmlBody: String? = null,
    val attachments: List<MailAttachment> = emptyList(),
    val inlineResources: List<MailAttachment> = emptyList(),
    val headers: MimeHeaders = MimeHeaders(),
    val parts: List<MimePart> = emptyList(),
    val rawBytes: ByteArray? = null
) {
    class Builder {
        private var from: MailAddress? = null
        private val to = mutableListOf<MailAddress>()
        private val cc = mutableListOf<MailAddress>()
        private val bcc = mutableListOf<MailAddress>()
        private var replyTo: MailAddress? = null
        private var subject: String = ""
        private var messageId: String? = null
        private var date: String? = null
        private var inReplyTo: String? = null
        private val references = mutableListOf<String>()
        private var textBody: String? = null
        private var htmlBody: String? = null
        private val attachments = mutableListOf<MailAttachment>()
        private val inlineResources = mutableListOf<MailAttachment>()
        private val headers = MimeHeaders()

        fun from(address: MailAddress) = apply { from = address }
        fun from(address: String, displayName: String? = null) = apply {
            from = if (displayName != null) MailAddress(address, displayName) else MailAddress.parse(address)
        }
        fun to(vararg addresses: MailAddress) = apply { to.addAll(addresses) }
        fun to(vararg addresses: String) = apply { addresses.forEach { to.add(MailAddress.parse(it)) } }
        fun cc(vararg addresses: MailAddress) = apply { cc.addAll(addresses) }
        fun cc(vararg addresses: String) = apply { addresses.forEach { cc.add(MailAddress.parse(it)) } }
        fun bcc(vararg addresses: MailAddress) = apply { bcc.addAll(addresses) }
        fun bcc(vararg addresses: String) = apply { addresses.forEach { bcc.add(MailAddress.parse(it)) } }
        fun replyTo(address: MailAddress) = apply { replyTo = address }
        fun replyTo(address: String) = apply { replyTo = MailAddress.parse(address) }
        fun subject(value: String) = apply { subject = value }
        fun messageId(value: String) = apply { messageId = value }
        fun date(value: String) = apply { date = value }
        fun inReplyTo(value: String) = apply { inReplyTo = value }
        fun references(vararg ids: String) = apply { references.addAll(ids) }
        fun text(body: String) = apply { textBody = body }
        fun html(body: String) = apply { htmlBody = body }
        fun attach(attachment: MailAttachment) = apply {
            if (attachment.contentId != null && attachment.disposition.equals("inline", ignoreCase = true)) {
                inlineResources.add(attachment)
            } else {
                attachments.add(attachment)
            }
        }
        fun attach(filename: String, content: ByteArray, contentType: String = "application/octet-stream") =
            attach(MailAttachment(filename = filename, contentType = contentType, content = content))
        fun inline(filename: String, contentId: String, content: ByteArray, contentType: String) =
            attach(MailAttachment(filename = filename, contentType = contentType, content = content, contentId = contentId, disposition = "inline"))
        fun header(name: String, value: String) = apply { headers.add(name, value) }

        fun build(): MailMessage = MailMessage(
            from = from,
            to = to.toList(),
            cc = cc.toList(),
            bcc = bcc.toList(),
            replyTo = replyTo,
            subject = subject,
            messageId = messageId,
            date = date,
            inReplyTo = inReplyTo,
            references = references.toList(),
            textBody = textBody,
            htmlBody = htmlBody,
            attachments = attachments.toList(),
            inlineResources = inlineResources.toList(),
            headers = headers.copy()
        )
    }

    fun allRecipients(): List<MailAddress> = to + cc + bcc

    fun encode(): ByteArray = MimeEncoder.encode(this)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MailMessage) return false
        return from == other.from &&
            to == other.to &&
            cc == other.cc &&
            bcc == other.bcc &&
            replyTo == other.replyTo &&
            subject == other.subject &&
            messageId == other.messageId &&
            date == other.date &&
            inReplyTo == other.inReplyTo &&
            references == other.references &&
            textBody == other.textBody &&
            htmlBody == other.htmlBody &&
            attachments == other.attachments &&
            inlineResources == other.inlineResources &&
            headers == other.headers &&
            parts == other.parts &&
            (if (rawBytes == null) other.rawBytes == null else other.rawBytes != null && rawBytes.contentEquals(other.rawBytes))
    }

    override fun hashCode(): Int {
        var result = from?.hashCode() ?: 0
        result = 31 * result + to.hashCode()
        result = 31 * result + cc.hashCode()
        result = 31 * result + bcc.hashCode()
        result = 31 * result + (replyTo?.hashCode() ?: 0)
        result = 31 * result + subject.hashCode()
        result = 31 * result + (messageId?.hashCode() ?: 0)
        result = 31 * result + (date?.hashCode() ?: 0)
        result = 31 * result + (inReplyTo?.hashCode() ?: 0)
        result = 31 * result + references.hashCode()
        result = 31 * result + (textBody?.hashCode() ?: 0)
        result = 31 * result + (htmlBody?.hashCode() ?: 0)
        result = 31 * result + attachments.hashCode()
        result = 31 * result + inlineResources.hashCode()
        result = 31 * result + headers.hashCode()
        result = 31 * result + parts.hashCode()
        result = 31 * result + (rawBytes?.contentHashCode() ?: 0)
        return result
    }

    companion object {
        fun builder(): Builder = Builder()
    }
}
