package com.nexustools.knode.system.http

/**
 * Raw decoded HTTP/2 frame containing the 9-byte header metadata and payload bytes.
 */
class KNodeHttp2Frame(
    val typeCode: Int,
    val flags: Int,
    val streamId: Int,
    val payload: ByteArray
) {
    val type: KNodeHttp2FrameType
        get() = KNodeHttp2FrameType.fromCode(typeCode)
}
