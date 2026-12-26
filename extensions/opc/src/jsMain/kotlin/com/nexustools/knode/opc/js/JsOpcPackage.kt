@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.opc.js

import com.nexustools.knode.codecs.js.JsBinaryValueCodec
import com.nexustools.knode.opc.OpcContentTypes
import com.nexustools.knode.opc.OpcPackage
import com.nexustools.knode.opc.OpcXmlDocument
import com.nexustools.knode.opc.js.internal.jsOpcPromise
import com.nexustools.knode.opc.js.internal.toByteArray
import com.nexustools.knode.opc.js.internal.toCommon
import com.nexustools.knode.opc.js.internal.toJs
import com.nexustools.knode.opc.js.internal.toUint8Array
import com.nexustools.knode.opc.js.internal.withJsOpcErrorMapping
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise

/**
 * JS-exported ECMA-376 Open Packaging Conventions (OPC) package container with Zstd default compression.
 */
@JsExport
@JsName("OpcPackage")
class JsOpcPackage() {
    private val delegate: OpcPackage = consumePendingPackage() ?: OpcPackage()

    val contentTypes: JsOpcContentTypes = JsOpcContentTypes.wrap(delegate.contentTypes)

    fun putPart(part: JsOpcPart): JsOpcPackage = withJsOpcErrorMapping {
        delegate.putPart(part.unwrap())
        this
    }

    fun putBytesPart(
        uri: String,
        bytes: Uint8Array,
        contentType: String = "application/octet-stream"
    ): JsOpcPart = withJsOpcErrorMapping {
        delegate.putBytesPart(uri, bytes.toByteArray(), contentType).toJs()
    }

    fun putTextPart(
        uri: String,
        text: String,
        contentType: String = "text/plain; charset=utf-8"
    ): JsOpcPart = withJsOpcErrorMapping {
        delegate.putTextPart(uri, text, contentType).toJs()
    }

    fun putXmlPart(
        uri: String,
        xml: String,
        contentType: String = OpcContentTypes.XML_CONTENT_TYPE
    ): JsOpcPart = withJsOpcErrorMapping {
        delegate.putXmlPart(uri, xml, contentType).toJs()
    }

    fun putXmlElementPart(
        uri: String,
        root: JsOpcXmlElement,
        contentType: String = OpcContentTypes.XML_CONTENT_TYPE,
        indent: Int = 2
    ): JsOpcPart = withJsOpcErrorMapping {
        delegate.putXmlPart(uri, OpcXmlDocument(root = root.toCommon()), contentType, indent = indent).toJs()
    }

    fun putBinaryValuePart(
        uri: String,
        value: Any?,
        contentType: String = "application/x-binary-json"
    ): JsOpcPart = withJsOpcErrorMapping {
        val bv = JsBinaryValueCodec.toBinaryValue(value.asDynamic())
        delegate.putBinaryValuePart(uri, bv, contentType).toJs()
    }

    fun getPart(uri: String): JsOpcPart = withJsOpcErrorMapping {
        delegate.getPart(uri).toJs()
    }

    fun getPartOrNull(uri: String): JsOpcPart? = withJsOpcErrorMapping {
        delegate.getPartOrNull(uri)?.toJs()
    }

    fun getBytesPart(uri: String): Uint8Array = withJsOpcErrorMapping {
        delegate.getBytesPart(uri).toUint8Array()
    }

    fun getTextPart(uri: String): String = withJsOpcErrorMapping {
        delegate.getTextPart(uri)
    }

    fun getXmlPart(uri: String): JsOpcXmlElement = withJsOpcErrorMapping {
        delegate.getXmlPart(uri).root.toJs()
    }

    fun getBinaryValuePart(uri: String): Any? = withJsOpcErrorMapping {
        JsBinaryValueCodec.fromBinaryValue(delegate.getBinaryValuePart(uri))
    }

    fun removePart(uri: String): Boolean = withJsOpcErrorMapping {
        delegate.removePart(uri)
    }

    fun listParts(): Array<String> = delegate.listParts().toTypedArray()

    fun hasPart(uri: String): Boolean = withJsOpcErrorMapping {
        delegate.hasPart(uri)
    }

    fun addRelationship(
        type: String,
        target: String,
        id: String? = null,
        targetMode: String? = null
    ): JsOpcRelationship = withJsOpcErrorMapping {
        delegate.addRelationship(type = type, target = target, id = id, targetMode = targetMode).toJs()
    }

    fun getRelationships(type: String? = null): Array<JsOpcRelationship> =
        delegate.getRelationships(type).map { it.toJs() }.toTypedArray()

    fun addPartRelationship(
        sourcePartUri: String,
        type: String,
        target: String,
        id: String? = null,
        targetMode: String? = null
    ): JsOpcRelationship = withJsOpcErrorMapping {
        delegate.addPartRelationship(
            sourcePartUri = sourcePartUri,
            type = type,
            target = target,
            id = id,
            targetMode = targetMode
        ).toJs()
    }

    fun getPartRelationships(
        sourcePartUri: String,
        type: String? = null
    ): Array<JsOpcRelationship> = withJsOpcErrorMapping {
        delegate.getPartRelationships(sourcePartUri, type).map { it.toJs() }.toTypedArray()
    }

    fun toUint8Array(
        compression: JsOpcCompressionOptions = JsOpcCompressionOptions(),
        forceZip64: Boolean = false
    ): Uint8Array = withJsOpcErrorMapping {
        delegate.toByteArray(compression.toCommon(), forceZip64 = forceZip64).toUint8Array()
    }

    fun toUint8ArrayAsync(
        compression: JsOpcCompressionOptions = JsOpcCompressionOptions(),
        forceZip64: Boolean = false
    ): Promise<Uint8Array> = jsOpcPromise {
        delegate.toByteArrayAsync(compression.toCommon(), forceZip64 = forceZip64).toUint8Array()
    }

    fun saveToFile(
        filePath: String,
        compression: JsOpcCompressionOptions = JsOpcCompressionOptions()
    ): Promise<Unit> = jsOpcPromise {
        delegate.saveToFile(filePath, compression.toCommon())
    }

    companion object {
        private var pendingPackage: OpcPackage? = null

        private fun consumePendingPackage(): OpcPackage? {
            val next = pendingPackage
            pendingPackage = null
            return next
        }

        internal fun wrap(delegate: OpcPackage): JsOpcPackage {
            pendingPackage = delegate
            return JsOpcPackage()
        }

        @JsStatic
        fun open(bytes: Uint8Array, dictionary: Uint8Array? = null): JsOpcPackage =
            withJsOpcErrorMapping {
                wrap(OpcPackage.open(bytes.toByteArray(), dictionary?.toByteArray()))
            }

        @JsStatic
        fun openAsync(bytes: Uint8Array, dictionary: Uint8Array? = null): Promise<JsOpcPackage> =
            jsOpcPromise {
                wrap(OpcPackage.openAsync(bytes.toByteArray(), dictionary?.toByteArray()))
            }

        @JsStatic
        fun openFile(filePath: String, dictionary: Uint8Array? = null): Promise<JsOpcPackage> =
            jsOpcPromise {
                wrap(OpcPackage.openFile(filePath, dictionary?.toByteArray()))
            }
    }
}
