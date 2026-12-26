package com.nexustools.knode.codecs.js

import com.nexustools.knode.codecs.ByteOrder
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@OptIn(ExperimentalJsExport::class)
@JsExport
@JsName("ByteOrder")
enum class JsByteOrder {
    LITTLE_ENDIAN,
    BIG_ENDIAN;

    @JsExport.Ignore
    fun toCommon(): ByteOrder = when (this) {
        LITTLE_ENDIAN -> ByteOrder.LITTLE_ENDIAN
        BIG_ENDIAN -> ByteOrder.BIG_ENDIAN
    }

    companion object {
        @JsExport.Ignore
        fun fromCommon(order: ByteOrder): JsByteOrder = when (order) {
            ByteOrder.LITTLE_ENDIAN -> LITTLE_ENDIAN
            ByteOrder.BIG_ENDIAN -> BIG_ENDIAN
        }
    }
}
