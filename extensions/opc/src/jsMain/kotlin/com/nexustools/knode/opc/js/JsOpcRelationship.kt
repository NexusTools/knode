@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.opc.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

/**
 * JS-exported ECMA-376 OPC relationship entry.
 */
@JsExport
@JsName("OpcRelationship")
class JsOpcRelationship(
    val id: String,
    val type: String,
    val target: String,
    val targetMode: String? = null
)
