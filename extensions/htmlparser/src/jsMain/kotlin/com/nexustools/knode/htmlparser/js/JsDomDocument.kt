@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.htmlparser.DomDocument
import com.nexustools.knode.htmlparser.DomNode
import com.nexustools.knode.htmlparser.DomUtils

/**
 * Root document container node (`type = DomNodeType.ROOT`) holding top-level DOM nodes.
 */
@JsExport
@JsName("DomDocument")
class JsDomDocument(
    children: Array<JsDomNode> = emptyArray()
) : JsDomNode() {
    @JsExport.Ignore
    val rawDocument: DomDocument = run {
        val pending = consumePendingRawNode<DomDocument>()
        if (pending != null) {
            pending
        } else {
            val doc = DomDocument()
            for (child in children) {
                runHtmlParserAction { DomUtils.appendChild(doc, child.raw) }
            }
            doc
        }
    }

    @JsExport.Ignore
    override val raw: DomNode
        get() = rawDocument

    init {
        register(rawDocument, this)
    }

    override val type: JsDomNodeType
        get() = JsDomNodeType.ROOT

    val children: Array<JsDomNode>
        get() {
            val list = rawDocument.children
            return Array(list.size) { i -> wrap(list[i]) }
        }
}
