@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.htmlparser.DomNode
import com.nexustools.knode.htmlparser.DomText

/**
 * Text leaf node (`type = DomNodeType.TEXT`) storing decoded character [data].
 */
@JsExport
@JsName("DomText")
class JsDomText(data: String) : JsDomNode() {
    @JsExport.Ignore
    val rawText: DomText = consumePendingRawNode<DomText>() ?: DomText(data)

    @JsExport.Ignore
    override val raw: DomNode
        get() = rawText

    init {
        register(rawText, this)
    }

    var data: String
        get() = rawText.data
        set(value) {
            rawText.data = value
        }

    override val type: JsDomNodeType
        get() = JsDomNodeType.TEXT
}
