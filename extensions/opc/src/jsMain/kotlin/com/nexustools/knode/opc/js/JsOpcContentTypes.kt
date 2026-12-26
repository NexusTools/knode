@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.opc.js

import com.nexustools.knode.opc.OpcContentTypes
import com.nexustools.knode.opc.js.internal.withJsOpcErrorMapping
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

/**
 * JS-exported `[Content_Types].xml` manager for OPC `Default` and `Override` mappings.
 */
@JsExport
@JsName("OpcContentTypes")
class JsOpcContentTypes() {
    internal var delegate: OpcContentTypes = consumePendingContentTypes() ?: OpcContentTypes()

    fun putDefault(extension: String, contentType: String) = withJsOpcErrorMapping {
        delegate.putDefault(extension, contentType)
    }

    fun removeDefault(extension: String): Boolean = delegate.removeDefault(extension)

    fun putOverride(partUri: String, contentType: String) = withJsOpcErrorMapping {
        delegate.putOverride(partUri, contentType)
    }

    fun removeOverride(partUri: String): Boolean = withJsOpcErrorMapping {
        delegate.removeOverride(partUri)
    }

    fun resolveContentType(partUri: String): String? = withJsOpcErrorMapping {
        delegate.resolveContentType(partUri)
    }

    fun defaultExtensions(): Array<String> = delegate.defaults.keys.toTypedArray()

    fun overridePartUris(): Array<String> = delegate.overrides.keys.toTypedArray()

    fun toXmlString(indent: Int = 2): String = delegate.toXmlString(indent)

    companion object {
        private var pendingContentTypes: OpcContentTypes? = null

        private fun consumePendingContentTypes(): OpcContentTypes? {
            val next = pendingContentTypes
            pendingContentTypes = null
            return next
        }

        internal fun wrap(delegate: OpcContentTypes): JsOpcContentTypes {
            pendingContentTypes = delegate
            return JsOpcContentTypes()
        }

        @JsStatic
        fun parse(xml: String): JsOpcContentTypes = withJsOpcErrorMapping {
            wrap(OpcContentTypes.parse(xml))
        }
    }
}
