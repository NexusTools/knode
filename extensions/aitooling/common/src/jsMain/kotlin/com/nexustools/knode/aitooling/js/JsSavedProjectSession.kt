@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("SavedProjectSession")
class JsSavedProjectSession(
    val id: String = "",
    val title: String = "",
    val folderPath: String = "",
    val isSSH: Boolean = false,
    val sshConfig: JsSshSessionConfig? = null
)
