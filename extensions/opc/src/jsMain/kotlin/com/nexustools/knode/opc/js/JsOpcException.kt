@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.opc.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

/**
 * JS-exported exception surfaced when an OPC archive, XML, compression, or part operation fails.
 */
@JsExport
@JsName("OpcException")
open class JsOpcException(
    override val message: String,
    val code: String = "ERR_OPC"
) : Throwable(message)
