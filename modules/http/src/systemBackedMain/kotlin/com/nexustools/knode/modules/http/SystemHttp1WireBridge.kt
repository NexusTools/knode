package com.nexustools.knode.modules.http

import com.nexustools.knode.system.http.KNodeHttp1BodyChunkEvent
import com.nexustools.knode.system.http.KNodeHttp1Header
import com.nexustools.knode.system.http.KNodeHttp1MessageCompleteEvent
import com.nexustools.knode.system.http.KNodeHttp1Mode
import com.nexustools.knode.system.http.KNodeHttp1ParseEvent
import com.nexustools.knode.system.http.KNodeHttp1RequestHeadEvent
import com.nexustools.knode.system.http.KNodeHttp1ResponseHeadEvent
import com.nexustools.knode.system.http.KNodeHttp1TrailersEvent
import com.nexustools.knode.system.http.KNodeHttp1WireCodec

internal class SystemHttp1WireBridge : Http1WireBridge {
    override fun createParser(responseMode: Boolean, maxHeaderBytes: Int): Http1ParserHandle {
        val codec = KNodeHttp1WireCodec(
            mode = if (responseMode) KNodeHttp1Mode.RESPONSE else KNodeHttp1Mode.REQUEST,
            maxHeaderBytes = maxHeaderBytes
        )
        return object : Http1ParserHandle {
            override fun feed(chunk: ByteArray): List<Http1ParseSignal> =
                codec.feed(chunk).map(::convertEvent)

            override fun finishOnEof(): List<Http1ParseSignal> =
                codec.finishOnEof().map(::convertEvent)
        }
    }

    override fun serializeRequest(method: String, target: String, headers: List<Pair<String, String>>): ByteArray =
        KNodeHttp1WireCodec.serializeRequest(method, target, headers.map { KNodeHttp1Header(it.first, it.second) })

    override fun serializeResponse(statusCode: Int, statusMessage: String, headers: List<Pair<String, String>>): ByteArray =
        KNodeHttp1WireCodec.serializeResponse(statusCode, statusMessage, headers.map { KNodeHttp1Header(it.first, it.second) })

    override fun serializeChunk(data: ByteArray): ByteArray =
        KNodeHttp1WireCodec.serializeChunk(data)

    override fun serializeFinalChunk(): ByteArray =
        KNodeHttp1WireCodec.serializeFinalChunk()

    private fun convertEvent(ev: KNodeHttp1ParseEvent): Http1ParseSignal = when (ev) {
        is KNodeHttp1RequestHeadEvent -> Http1ParseSignal.RequestHead(
            method = ev.head.method,
            target = ev.head.target,
            httpVersion = ev.head.httpVersion,
            headers = ev.head.headers.map { it.name to it.value }
        )
        is KNodeHttp1ResponseHeadEvent -> Http1ParseSignal.ResponseHead(
            httpVersion = ev.head.httpVersion,
            statusCode = ev.head.statusCode,
            statusMessage = ev.head.statusMessage,
            headers = ev.head.headers.map { it.name to it.value }
        )
        is KNodeHttp1BodyChunkEvent -> Http1ParseSignal.BodyChunk(ev.data)
        is KNodeHttp1TrailersEvent -> Http1ParseSignal.Trailers(ev.trailers.map { it.name to it.value })
        KNodeHttp1MessageCompleteEvent -> Http1ParseSignal.MessageComplete
    }
}
