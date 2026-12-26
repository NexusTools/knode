package com.nexustools.knode.express

import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.path.KNodePath

/**
 * Express response wrapper over [KNodeHttpServerResponse] providing fluent status, header,
 * body, JSON, redirect, file, cookie, and template rendering helpers.
 */
class ExpressResponse(
    val raw: KNodeHttpServerResponse,
    var app: ExpressApplication? = null
) {
    val locals: MutableMap<String, Any?> = LinkedHashMap()
    var compressionHandler: ((KNodeBuffer) -> Pair<String, KNodeBuffer>?)? = null

    val headersSent: Boolean
        get() = raw.headersSent

    fun status(code: Int): ExpressResponse {
        raw.statusCode = code
        raw.statusMessage = ExpressStatusCodes.phrase(code)
        return this
    }

    fun set(field: String, value: String): ExpressResponse {
        raw.setHeader(field, value)
        return this
    }

    fun set(headers: Map<String, String>): ExpressResponse {
        for ((k, v) in headers) {
            raw.setHeader(k, v)
        }
        return this
    }

    fun get(field: String): String? = raw.getHeader(field)

    fun type(contentType: String): ExpressResponse =
        set("Content-Type", ExpressMimeTypes.lookup(contentType))

    suspend fun send(body: Any? = null): ExpressResponse {
        when (body) {
            null -> {
                end()
            }
            is KNodeBuffer -> {
                if (get("Content-Type") == null) {
                    type("bin")
                }
                writeBuffer(body)
            }
            is ByteArray -> {
                val buf = KNodeBuffer.from(body)
                if (get("Content-Type") == null) {
                    type("bin")
                }
                writeBuffer(buf)
            }
            is String -> {
                if (get("Content-Type") == null) {
                    val trimmed = body.trimStart()
                    if (trimmed.startsWith('<')) type("html") else type("text")
                }
                val buf = KNodeBuffer.from(body, KNodeBufferEncoding.UTF8)
                writeBuffer(buf)
            }
            else -> json(body)
        }
        return this
    }

    suspend fun json(value: Any?): ExpressResponse {
        if (get("Content-Type") == null) {
            type("json")
        }
        val serialized = stringifyJson(value)
        val buf = KNodeBuffer.from(serialized, KNodeBufferEncoding.UTF8)
        writeBuffer(buf)
        return this
    }

    private suspend fun writeBuffer(buf: KNodeBuffer) {
        val compressed = compressionHandler?.invoke(buf)
        val payload = if (compressed != null) {
            set("Content-Encoding", compressed.first)
            compressed.second
        } else {
            buf
        }
        set("Content-Length", payload.length.toString())
        raw.write(payload)
        end()
    }

    suspend fun sendStatus(code: Int): ExpressResponse {
        status(code)
        type("text")
        return send(ExpressStatusCodes.phrase(code))
    }

    suspend fun redirect(url: String, code: Int = 302): ExpressResponse {
        status(code)
        set("Location", url)
        end()
        return this
    }

    suspend fun sendFile(path: String): ExpressResponse {
        val resolved = KNodePath.resolve(path)
        val content = KNodeFs.readFile(resolved).await()
        if (get("Content-Type") == null) {
            type(resolved)
        }
        writeBuffer(content)
        return this
    }

    fun cookie(
        name: String,
        value: String,
        options: Map<String, Any?> = emptyMap()
    ): ExpressResponse {
        val sb = StringBuilder("$name=$value")
        val maxAge = options["maxAge"]
        if (maxAge != null) sb.append("; Max-Age=").append(maxAge)
        val domain = options["domain"]
        if (domain != null) sb.append("; Domain=").append(domain)
        val path = options["path"] ?: "/"
        sb.append("; Path=").append(path)
        val expires = options["expires"]
        if (expires != null) sb.append("; Expires=").append(expires)
        if (options["httpOnly"] == true) sb.append("; HttpOnly")
        if (options["secure"] == true) sb.append("; Secure")
        val sameSite = options["sameSite"]
        if (sameSite != null) sb.append("; SameSite=").append(sameSite)

        val existing = get("Set-Cookie")
        val newCookie = sb.toString()
        set("Set-Cookie", if (existing.isNullOrEmpty()) newCookie else "$existing\n$newCookie")
        return this
    }

    fun clearCookie(
        name: String,
        options: Map<String, Any?> = emptyMap()
    ): ExpressResponse {
        val cleared = LinkedHashMap<String, Any?>(options)
        cleared["maxAge"] = 0
        cleared["expires"] = "Thu, 01 Jan 1970 00:00:00 GMT"
        return cookie(name, "", cleared)
    }

    suspend fun render(view: String, renderLocals: Map<String, Any?> = emptyMap()): ExpressResponse {
        val application = app
            ?: throw ExpressException("Cannot render view '$view' without an attached ExpressApplication.", statusCode = 500, code = "ERR_EXPRESS_NO_APP")
        val viewsDir = application.getSetting("views")?.toString() ?: "."
        val defaultExt = application.getSetting("view engine")?.toString()
        val fileName = if (!view.contains('.') && !defaultExt.isNullOrBlank()) {
            "$view.${defaultExt.trimStart('.')}"
        } else {
            view
        }
        val dot = fileName.lastIndexOf('.')
        val ext = if (dot >= 0) fileName.substring(dot + 1).lowercase() else {
            throw ExpressException("No default view engine was specified and no extension was provided for view '$view'.", statusCode = 500, code = "ERR_EXPRESS_VIEW_ENGINE")
        }
        val engine = application.getEngine(ext)
            ?: throw ExpressException("No view engine registered for extension '.$ext'.", statusCode = 500, code = "ERR_EXPRESS_VIEW_ENGINE")
        val fullPath = KNodePath.resolve(viewsDir, fileName)
        val merged = LinkedHashMap<String, Any?>()
        merged.putAll(application.locals)
        merged.putAll(locals)
        merged.putAll(renderLocals)
        val html = engine.render(fullPath, merged)
        type("html")
        return send(html)
    }

    suspend fun end(chunk: Any? = null): ExpressResponse {
        when (chunk) {
            null -> raw.end().await()
            is KNodeBuffer -> raw.end(chunk).await()
            is ByteArray -> raw.end(KNodeBuffer.from(chunk)).await()
            is String -> raw.end(KNodeBuffer.from(chunk, KNodeBufferEncoding.UTF8)).await()
            else -> raw.end(KNodeBuffer.from(chunk.toString(), KNodeBufferEncoding.UTF8)).await()
        }
        return this
    }

    private fun stringifyJson(value: Any?): String = when (value) {
        null -> "null"
        is Boolean, is Number -> value.toString()
        is String -> buildString(value.length + 2) {
            append('"')
            for (ch in value) {
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch < ' ') {
                        append("\\u")
                        append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        append(ch)
                    }
                }
            }
            append('"')
        }
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { (k, v) ->
            "${stringifyJson(k?.toString() ?: "null")}:${stringifyJson(v)}"
        }
        is Iterable<*> -> value.joinToString(",", "[", "]") { stringifyJson(it) }
        is Array<*> -> value.joinToString(",", "[", "]") { stringifyJson(it) }
        else -> stringifyJson(value.toString())
    }
}
