package com.nexustools.knode.modules.http2

import com.nexustools.knode.model.KNodeHttp2Settings

internal data class Http2HeaderEntry(
    val name: String,
    val value: String,
    val sensitive: Boolean = false
)

internal sealed interface Http2WireSignal {
    data class Headers(
        val streamId: Int,
        val headers: List<Http2HeaderEntry>,
        val endStream: Boolean
    ) : Http2WireSignal

    data class Data(
        val streamId: Int,
        val data: ByteArray,
        val endStream: Boolean
    ) : Http2WireSignal

    data class Settings(
        val ack: Boolean,
        val parameters: Map<Int, Long>
    ) : Http2WireSignal

    data class Ping(
        val ack: Boolean,
        val opaqueData: ByteArray
    ) : Http2WireSignal

    data class GoAway(
        val lastStreamId: Int,
        val errorCode: Long,
        val debugData: ByteArray
    ) : Http2WireSignal

    data class RstStream(
        val streamId: Int,
        val errorCode: Long
    ) : Http2WireSignal

    data class WindowUpdate(
        val streamId: Int,
        val windowSizeIncrement: Int
    ) : Http2WireSignal

    data class PushPromise(
        val streamId: Int,
        val promisedStreamId: Int,
        val headers: List<Http2HeaderEntry>
    ) : Http2WireSignal
}

internal interface Http2WireCodecHandle {
    val localSettings: KNodeHttp2Settings
    val remoteSettings: KNodeHttp2Settings
    fun clientPrefaceBytes(): ByteArray
    fun feed(chunk: ByteArray): List<Http2WireSignal>
    fun encodeSettings(settings: KNodeHttp2Settings): ByteArray
    fun encodeSettingsAck(): ByteArray
    fun encodeHeaders(streamId: Int, headers: List<Http2HeaderEntry>, endStream: Boolean): ByteArray
    fun encodeData(streamId: Int, data: ByteArray, endStream: Boolean): ByteArray
    fun encodePing(opaqueData: ByteArray, ack: Boolean): ByteArray
    fun encodeGoAway(lastStreamId: Int, errorCode: Long, debugData: ByteArray = ByteArray(0)): ByteArray
    fun encodeRstStream(streamId: Int, errorCode: Long): ByteArray
    fun encodeWindowUpdate(streamId: Int, increment: Int): ByteArray
    fun encodePushPromise(streamId: Int, promisedStreamId: Int, headers: List<Http2HeaderEntry>): ByteArray
}

internal interface Http2WireFactory {
    fun createCodec(localSettings: KNodeHttp2Settings): Http2WireCodecHandle
}
