@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.htmlparser.DomCdata
import com.nexustools.knode.htmlparser.DomNode
import com.nexustools.knode.htmlparser.DomUtils

/**
 * CDATA section container node (`type = DomNodeType.CDATA`) holding unescaped text [children].
 */
@JsExport
@JsName("DomCdata")
class JsDomCdata(
    children: Array<JsDomNode> = emptyArray()
) : JsDomNode() {
    @JsExport.Ignore
    val rawCdata: DomCdata = run {
        val pending = consumePendingRawNode<DomCdata>()
        if (pending != null) {
            pending
        } else {
            val cdata = DomCdata()
            for (child in children) {
                runHtmlParserAction { DomUtils.appendChild(cdata, child.raw) }
            }
            cdata
        }
    }

    @JsExport.Ignore
    override val raw: DomNode
        get() = rawCdata

    init {
        register(rawCdata, this)
    }

    val children: Array<JsDomNode>
        get() {
            val list = rawCdata.children
            return Array(list.size) { i -> wrap(list[i]) }
        }

    override val type: JsDomNodeType
        get() = JsDomNodeType.CDATA
}
