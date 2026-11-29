package com.nexustools.knode.modules.http

internal sealed interface Http1ParseSignal {
    data class RequestHead(
        val method: String,
        val target: String,
        val httpVersion: String,
        val headers: List<Pair<String, String>>
    ) : Http1ParseSignal

    data class ResponseHead(
        val httpVersion: String,
        val statusCode: Int,
        val statusMessage: String,
        val headers: List<Pair<String, String>>
    ) : Http1ParseSignal

    data class BodyChunk(val data: ByteArray) : Http1ParseSignal
    data class Trailers(val headers: List<Pair<String, String>>) : Http1ParseSignal
    data object MessageComplete : Http1ParseSignal
}

internal interface Http1ParserHandle {
    fun feed(chunk: ByteArray): List<Http1ParseSignal>
    fun finishOnEof(): List<Http1ParseSignal>
}

internal interface Http1WireBridge {
    fun createParser(responseMode: Boolean, maxHeaderBytes: Int): Http1ParserHandle
    fun serializeRequest(method: String, target: String, headers: List<Pair<String, String>>): ByteArray
    fun serializeResponse(statusCode: Int, statusMessage: String, headers: List<Pair<String, String>>): ByteArray
    fun serializeChunk(data: ByteArray): ByteArray
    fun serializeFinalChunk(): ByteArray
}
