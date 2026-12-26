@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("SshSessionConfig")
class JsSshSessionConfig(
    val host: String = "",
    val port: Int = 22,
    val username: String = "",
    val auth: String = "",
    val remotePath: String = ""
)
