package com.nexustools.knode.aitooling.tools

import com.nexustools.knode.aitooling.providers.ChatImageAttachment

/**
 * Structured result returned by an AI tool, supporting both text payload and optional image
 * attachments for multimodal vision models plus UI preview thumbnails.
 */
data class AiToolResult(
    val text: String,
    val images: List<ChatImageAttachment> = emptyList(),
    val previewBase64: String? = null,
    val previewMimeType: String = "image/png"
)
