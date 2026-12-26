package com.nexustools.knode.express

/**
 * File extension and shorthand type name to MIME Content-Type lookup table.
 */
object ExpressMimeTypes {
    private val BY_EXTENSION: Map<String, String> = mapOf(
        "html" to "text/html; charset=utf-8",
        "htm" to "text/html; charset=utf-8",
        "css" to "text/css; charset=utf-8",
        "js" to "application/javascript; charset=utf-8",
        "mjs" to "application/javascript; charset=utf-8",
        "json" to "application/json; charset=utf-8",
        "xml" to "application/xml; charset=utf-8",
        "txt" to "text/plain; charset=utf-8",
        "text" to "text/plain; charset=utf-8",
        "csv" to "text/csv; charset=utf-8",
        "md" to "text/markdown; charset=utf-8",
        "svg" to "image/svg+xml",
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "gif" to "image/gif",
        "webp" to "image/webp",
        "ico" to "image/x-icon",
        "bmp" to "image/bmp",
        "avif" to "image/avif",
        "woff" to "font/woff",
        "woff2" to "font/woff2",
        "ttf" to "font/ttf",
        "otf" to "font/otf",
        "eot" to "application/vnd.ms-fontobject",
        "pdf" to "application/pdf",
        "zip" to "application/zip",
        "gz" to "application/gzip",
        "tar" to "application/x-tar",
        "wasm" to "application/wasm",
        "mp3" to "audio/mpeg",
        "wav" to "audio/wav",
        "ogg" to "audio/ogg",
        "mp4" to "video/mp4",
        "webm" to "video/webm",
        "bin" to "application/octet-stream",
        "form" to "application/x-www-form-urlencoded",
        "urlencoded" to "application/x-www-form-urlencoded"
    )

    fun lookup(pathOrExtension: String): String {
        val trimmed = pathOrExtension.trim()
        if (trimmed.isEmpty()) return "application/octet-stream"
        if (trimmed.contains('/')) return trimmed
        val dot = trimmed.lastIndexOf('.')
        val ext = (if (dot >= 0) trimmed.substring(dot + 1) else trimmed).lowercase()
        return BY_EXTENSION[ext] ?: "application/octet-stream"
    }
}
