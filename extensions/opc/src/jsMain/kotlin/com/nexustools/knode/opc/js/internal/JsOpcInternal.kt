package com.nexustools.knode.opc.js.internal

import com.nexustools.knode.opc.OpcCompressionAlgorithm
import com.nexustools.knode.opc.OpcCompressionOptions
import com.nexustools.knode.opc.OpcException
import com.nexustools.knode.opc.OpcPart
import com.nexustools.knode.opc.OpcPartUri
import com.nexustools.knode.opc.OpcRelationship
import com.nexustools.knode.opc.OpcXmlElement
import com.nexustools.knode.opc.OpcZipEntry
import com.nexustools.knode.opc.js.JsOpcCompressionAlgorithm
import com.nexustools.knode.opc.js.JsOpcCompressionOptions
import com.nexustools.knode.opc.js.JsOpcException
import com.nexustools.knode.opc.js.JsOpcPart
import com.nexustools.knode.opc.js.JsOpcRelationship
import com.nexustools.knode.opc.js.JsOpcXmlElement
import com.nexustools.knode.opc.js.JsOpcZipEntry
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.promise
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array
import kotlin.js.Promise

internal fun ByteArray.toUint8Array(): Uint8Array {
    if (isEmpty()) return Uint8Array(0)
    val i8 = this.copyOf().unsafeCast<Int8Array>()
    return Uint8Array(i8.buffer, i8.byteOffset, i8.byteLength)
}

internal fun Uint8Array.toByteArray(): ByteArray {
    if (byteLength == 0) return ByteArray(0)
    return Int8Array(buffer, byteOffset, byteLength).unsafeCast<ByteArray>().copyOf()
}

internal fun JsOpcCompressionAlgorithm.toCommon(): OpcCompressionAlgorithm = when (this) {
    JsOpcCompressionAlgorithm.ZSTD -> OpcCompressionAlgorithm.ZSTD
    JsOpcCompressionAlgorithm.DEFLATE -> OpcCompressionAlgorithm.DEFLATE
    JsOpcCompressionAlgorithm.STORE -> OpcCompressionAlgorithm.STORE
}

internal fun OpcCompressionAlgorithm.toJs(): JsOpcCompressionAlgorithm = when (this) {
    OpcCompressionAlgorithm.ZSTD -> JsOpcCompressionAlgorithm.ZSTD
    OpcCompressionAlgorithm.DEFLATE -> JsOpcCompressionAlgorithm.DEFLATE
    OpcCompressionAlgorithm.STORE -> JsOpcCompressionAlgorithm.STORE
}

internal fun JsOpcCompressionOptions.toCommon(): OpcCompressionOptions =
    OpcCompressionOptions(
        algorithm = algorithm.toCommon(),
        level = level,
        dictionary = dictionary?.toByteArray(),
        storeExtensions = storeExtensions.toSet(),
        perPartAlgorithm = perPartAlgorithmMapSnapshot()
    )

internal fun OpcZipEntry.toJs(): JsOpcZipEntry = JsOpcZipEntry(
    path = path,
    data = data.toUint8Array(),
    compressionMethod = compressionMethod,
    crc32 = crc32.toDouble(),
    compressedSize = compressedSize.toDouble(),
    uncompressedSize = uncompressedSize.toDouble(),
    dosTime = dosTime,
    dosDate = dosDate
)

internal fun JsOpcZipEntry.toCommon(): OpcZipEntry = OpcZipEntry(
    path = path,
    data = data.toByteArray(),
    compressionMethod = compressionMethod,
    crc32 = crc32.toLong().toUInt(),
    compressedSize = compressedSize.toLong(),
    uncompressedSize = uncompressedSize.toLong(),
    dosTime = dosTime,
    dosDate = dosDate
)

internal fun OpcXmlElement.toJs(): JsOpcXmlElement {
    val jsChildren = Array(children.size) { idx -> children[idx].toJs() }
    return JsOpcXmlElement(
        tagName = tagName,
        attributes = stringMapToJsObject(attributes),
        children = jsChildren,
        textContent = textContent
    )
}

internal fun JsOpcXmlElement.toCommon(): OpcXmlElement {
    val childList = children.map { it.toCommon() }
    return OpcXmlElement(
        tagName = tagName,
        attributes = dynamicToStringMap(attributes.asDynamic()),
        children = childList,
        textContent = textContent
    )
}

internal fun OpcRelationship.toJs(): JsOpcRelationship = JsOpcRelationship(
    id = id,
    type = type,
    target = target,
    targetMode = targetMode
)

internal fun OpcPart.toJs(): JsOpcPart = JsOpcPart(
    uri = uri.value,
    contentType = contentType,
    bytes = bytes.toUint8Array()
)

internal fun OpcPart.toCommonUri(): OpcPartUri = uri

internal fun stringMapToJsObject(map: Map<String, String>): dynamic {
    val obj = js("{}")
    for ((k, v) in map) {
        obj[k] = v
    }
    return obj
}

internal fun dynamicToStringMap(raw: dynamic): LinkedHashMap<String, String> {
    val out = LinkedHashMap<String, String>()
    if (raw == null || raw == undefined) return out
    val isMap = js("raw instanceof Map") as Boolean
    if (isMap) {
        val entries = raw.entries()
        while (true) {
            val next = entries.next()
            if (next.done as Boolean) break
            val pair = next.value
            val k = pair[0]?.toString() ?: continue
            val v = pair[1]?.toString() ?: ""
            out[k] = v
        }
        return out
    }
    val keys = js("Object.keys(raw)").unsafeCast<Array<String>>()
    for (k in keys) {
        val v = raw[k]
        if (v != null && v != undefined) {
            out[k] = v.toString()
        }
    }
    return out
}

internal fun dynamicToAlgorithmMap(raw: dynamic): LinkedHashMap<String, OpcCompressionAlgorithm> {
    val out = LinkedHashMap<String, OpcCompressionAlgorithm>()
    if (raw == null || raw == undefined) return out
    val isMap = js("raw instanceof Map") as Boolean
    if (isMap) {
        val entries = raw.entries()
        while (true) {
            val next = entries.next()
            if (next.done as Boolean) break
            val pair = next.value
            val k = pair[0]?.toString() ?: continue
            parseAlgorithmDynamic(pair[1])?.let { out[k] = it }
        }
        return out
    }
    val keys = js("Object.keys(raw)").unsafeCast<Array<String>>()
    for (k in keys) {
        parseAlgorithmDynamic(raw[k])?.let { out[k] = it }
    }
    return out
}

private fun parseAlgorithmDynamic(v: dynamic): OpcCompressionAlgorithm? {
    if (v == null || v == undefined) return null
    if (v is JsOpcCompressionAlgorithm) return (v as JsOpcCompressionAlgorithm).toCommon()
    if (v is OpcCompressionAlgorithm) return v as OpcCompressionAlgorithm
    val typeName = js("typeof v") as String
    return when (typeName) {
        "number" -> OpcCompressionAlgorithm.fromZipMethod((v as Number).toInt())
        "string" -> when ((v as String).uppercase()) {
            "ZSTD" -> OpcCompressionAlgorithm.ZSTD
            "DEFLATE" -> OpcCompressionAlgorithm.DEFLATE
            "STORE" -> OpcCompressionAlgorithm.STORE
            else -> null
        }
        else -> {
            val method = v.zipMethod
            if (method != null && method != undefined) {
                OpcCompressionAlgorithm.fromZipMethod((method as Number).toInt())
            } else {
                null
            }
        }
    }
}

internal inline fun <T> withJsOpcErrorMapping(block: () -> T): T =
    try {
        block()
    } catch (err: JsOpcException) {
        throw err
    } catch (err: OpcException) {
        throw JsOpcException(message = err.message, code = err.code)
    }

@OptIn(DelicateCoroutinesApi::class)
internal fun <T> jsOpcPromise(block: suspend () -> T): Promise<T> =
    GlobalScope.promise {
        try {
            block()
        } catch (err: JsOpcException) {
            throw err
        } catch (err: OpcException) {
            throw JsOpcException(message = err.message, code = err.code)
        }
    }
