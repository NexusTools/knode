@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.js.internal.toJs
import com.nexustools.knode.aitooling.session.DEFAULT_REASONING_LEVEL_OPTIONS
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("SessionConstants")
class JsSessionConstants private constructor() {
    companion object {
        @JsStatic
        val DEFAULT_REASONING_LEVEL_OPTIONS_LIST: Array<JsReasoningLevelDescriptor> =
            DEFAULT_REASONING_LEVEL_OPTIONS.map {
                JsReasoningLevelDescriptor(
                    level = it.level.toJs(),
                    title = it.title,
                    desc = it.desc,
                    badge = it.badge,
                    shortLabel = it.shortLabel
                )
            }.toTypedArray()
    }
}
