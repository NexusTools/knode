package com.nexustools.knode.modules.http2

import com.nexustools.knode.model.KNodeHttp2Settings
import com.nexustools.knode.system.http.KNodeHttp2DataEvent
import com.nexustools.knode.system.http.KNodeHttp2Event
import com.nexustools.knode.system.http.KNodeHttp2FrameFlags
import com.nexustools.knode.system.http.KNodeHttp2FrameType
import com.nexustools.knode.system.http.KNodeHttp2GoAwayEvent
import com.nexustools.knode.system.http.KNodeHttp2Header
import com.nexustools.knode.system.http.KNodeHttp2HeadersEvent
import com.nexustools.knode.system.http.KNodeHttp2PingEvent
import com.nexustools.knode.system.http.KNodeHttp2PriorityEvent
import com.nexustools.knode.system.http.KNodeHttp2PushPromiseEvent
import com.nexustools.knode.system.http.KNodeHttp2RstStreamEvent
import com.nexustools.knode.system.http.KNodeHttp2SettingsEvent
import com.nexustools.knode.system.http.KNodeHttp2WindowUpdateEvent
import com.nexustools.knode.system.http.KNodeHttp2WireEngine
import com.nexustools.knode.system.http.KNodeHttp2Settings as SysHttp2Settings

internal class SystemHttp2WireBridge : Http2WireFactory {
    override fun createCodec(localSettings: KNodeHttp2Settings): Http2WireCodecHandle {
        val engine = KNodeHttp2WireEngine(initialLocalSettings = toSys(localSettings))
        return object : Http2WireCodecHandle {
            override val localSettings: KNodeHttp2Settings
                get() = fromSys(engine.localSettings)

            override val remoteSettings: KNodeHttp2Settings
                get() = fromSys(engine.remoteSettings)

            override fun clientPrefaceBytes(): ByteArray = KNodeHttp2WireEngine.CLIENT_PREFACE_BYTES

            override fun feed(chunk: ByteArray): List<Http2WireSignal> =
                engine.feedEvents(chunk).mapNotNull(::convertEvent)

            override fun encodeSettings(settings: KNodeHttp2Settings): ByteArray =
                engine.encodeSettings(toSys(settings))

            override fun encodeSettingsAck(): ByteArray = engine.encodeSettingsAck()

            override fun encodeHeaders(streamId: Int, headers: List<Http2HeaderEntry>, endStream: Boolean): ByteArray =
                engine.encodeHeaders(
                    streamId = streamId,
                    headers = headers.map { KNodeHttp2Header(it.name, it.value, it.sensitive) },
                    endStream = endStream
                )

            override fun encodeData(streamId: Int, data: ByteArray, endStream: Boolean): ByteArray =
                engine.encodeData(streamId = streamId, data = data, endStream = endStream)

            override fun encodePing(opaqueData: ByteArray, ack: Boolean): ByteArray =
                engine.encodePing(opaqueData, ack)

            override fun encodeGoAway(lastStreamId: Int, errorCode: Long, debugData: ByteArray): ByteArray =
                engine.encodeGoAway(lastStreamId, errorCode, debugData)

            override fun encodeRstStream(streamId: Int, errorCode: Long): ByteArray =
                engine.encodeRstStream(streamId, errorCode)

            override fun encodeWindowUpdate(streamId: Int, increment: Int): ByteArray =
                engine.encodeWindowUpdate(streamId, increment)

            override fun encodePushPromise(streamId: Int, promisedStreamId: Int, headers: List<Http2HeaderEntry>): ByteArray {
                val block = engine.hpackEncoder.encode(headers.map { KNodeHttp2Header(it.name, it.value, it.sensitive) })
                val payload = ByteArray(4 + block.size)
                payload[0] = ((promisedStreamId ushr 24) and 0x7F).toByte()
                payload[1] = ((promisedStreamId ushr 16) and 0xFF).toByte()
                payload[2] = ((promisedStreamId ushr 8) and 0xFF).toByte()
                payload[3] = (promisedStreamId and 0xFF).toByte()
                block.copyInto(payload, 4)
                return KNodeHttp2WireEngine.encodeFrame(
                    typeCode = KNodeHttp2FrameType.PUSH_PROMISE.code,
                    flags = KNodeHttp2FrameFlags.END_HEADERS,
                    streamId = streamId,
                    payload = payload
                )
            }
        }
    }

    private fun convertEvent(ev: KNodeHttp2Event): Http2WireSignal? = when (ev) {
        is KNodeHttp2HeadersEvent -> Http2WireSignal.Headers(
            streamId = ev.streamId,
            headers = ev.headers.map { Http2HeaderEntry(it.name, it.value, it.sensitive) },
            endStream = ev.endStream
        )
        is KNodeHttp2DataEvent -> Http2WireSignal.Data(ev.streamId, ev.data, ev.endStream)
        is KNodeHttp2SettingsEvent -> Http2WireSignal.Settings(ev.ack, ev.parameters)
        is KNodeHttp2PingEvent -> Http2WireSignal.Ping(ev.ack, ev.opaqueData)
        is KNodeHttp2GoAwayEvent -> Http2WireSignal.GoAway(ev.lastStreamId, ev.errorCode, ev.debugData)
        is KNodeHttp2RstStreamEvent -> Http2WireSignal.RstStream(ev.streamId, ev.errorCode)
        is KNodeHttp2WindowUpdateEvent -> Http2WireSignal.WindowUpdate(ev.streamId, ev.windowSizeIncrement)
        is KNodeHttp2PushPromiseEvent -> Http2WireSignal.PushPromise(
            streamId = ev.streamId,
            promisedStreamId = ev.promisedStreamId,
            headers = ev.headers.map { Http2HeaderEntry(it.name, it.value, it.sensitive) }
        )
        is KNodeHttp2PriorityEvent -> null
    }

    private fun toSys(s: KNodeHttp2Settings): SysHttp2Settings = SysHttp2Settings(
        headerTableSize = s.headerTableSize,
        enablePush = s.enablePush,
        maxConcurrentStreams = s.maxConcurrentStreams.toLong(),
        initialWindowSize = s.initialWindowSize,
        maxFrameSize = s.maxFrameSize,
        maxHeaderListSize = s.maxHeaderListSize.toLong()
    )

    private fun fromSys(s: SysHttp2Settings): KNodeHttp2Settings = KNodeHttp2Settings(
        headerTableSize = s.headerTableSize,
        enablePush = s.enablePush,
        initialWindowSize = s.initialWindowSize,
        maxFrameSize = s.maxFrameSize,
        maxConcurrentStreams = s.maxConcurrentStreams.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
        maxHeaderListSize = s.maxHeaderListSize.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    )
}
