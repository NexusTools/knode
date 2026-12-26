@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.htmlparser.DomCdata
import com.nexustools.knode.htmlparser.DomComment
import com.nexustools.knode.htmlparser.DomDocument
import com.nexustools.knode.htmlparser.DomElement
import com.nexustools.knode.htmlparser.DomNode
import com.nexustools.knode.htmlparser.DomProcessingInstruction
import com.nexustools.knode.htmlparser.DomText
import com.nexustools.knode.htmlparser.HtmlParseException

/**
 * Base DOM node exported to JavaScript/TypeScript, maintaining doubly-linked sibling pointers
 * ([prev], [next]), [parent] linkage, and optional source offsets ([startIndex], [endIndex]).
 */
@JsExport
@JsName("DomNode")
abstract class JsDomNode protected constructor() {
    @JsExport.Ignore
    abstract val raw: DomNode

    abstract val type: JsDomNodeType

    var parent: JsDomNode?
        get() = raw.parent?.let { wrap(it) }
        set(value) {
            raw.parent = value?.raw
        }

    var prev: JsDomNode?
        get() = raw.prev?.let { wrap(it) }
        set(value) {
            raw.prev = value?.raw
        }

    var next: JsDomNode?
        get() = raw.next?.let { wrap(it) }
        set(value) {
            raw.next = value?.raw
        }

    var startIndex: Int?
        get() = raw.startIndex
        set(value) {
            raw.startIndex = value
        }

    var endIndex: Int?
        get() = raw.endIndex
        set(value) {
            raw.endIndex = value
        }

    val childNodes: Array<JsDomNode>
        get() {
            val list = raw.childNodes
            return Array(list.size) { i -> wrap(list[i]) }
        }

    /**
     * Creates a shallow or deep copy of this node (detached from parent/siblings).
     */
    fun cloneNode(recursive: Boolean = false): JsDomNode = wrap(raw.cloneNode(recursive))

    @JsExport.Ignore
    companion object {
        private val wrapperCache: dynamic = js("new WeakMap()")
        private var pendingRawNode: DomNode? = null

        fun wrap(node: DomNode): JsDomNode {
            val existing: dynamic = wrapperCache.get(node)
            if (existing != null && existing !== undefined) {
                return existing.unsafeCast<JsDomNode>()
            }
            val created: JsDomNode = withPendingRawNode(node) {
                when (node) {
                    is DomDocument -> JsDomDocument()
                    is DomElement -> JsDomElement(node.name)
                    is DomText -> JsDomText(node.data)
                    is DomComment -> JsDomComment(node.data)
                    is DomCdata -> JsDomCdata()
                    is DomProcessingInstruction -> JsDomProcessingInstruction(node.name, node.data)
                    else -> throw HtmlParseException(
                        "Unsupported DomNode subtype: ${node::class.simpleName}",
                        code = "ERR_HTMLPARSER_DOM_NODE"
                    )
                }
            }
            wrapperCache.set(node, created)
            return created
        }

        internal fun register(node: DomNode, wrapper: JsDomNode) {
            wrapperCache.set(node, wrapper)
        }

        internal inline fun <reified T : DomNode> consumePendingRawNode(): T? {
            val node = pendingRawNode
            if (node is T) {
                pendingRawNode = null
                return node
            }
            return null
        }

        private inline fun <R> withPendingRawNode(node: DomNode, block: () -> R): R {
            val prev = pendingRawNode
            pendingRawNode = node
            return try {
                block()
            } finally {
                pendingRawNode = prev
            }
        }
    }
}

internal fun toDomNodeList(nodesOrRoot: dynamic): List<DomNode> {
    if (nodesOrRoot is JsDomNode) {
        return listOf((nodesOrRoot as JsDomNode).raw)
    }
    if (js("Array.isArray(nodesOrRoot)") as Boolean) {
        val len = (nodesOrRoot.length as Number).toInt()
        val out = ArrayList<DomNode>(len)
        for (i in 0 until len) {
            val item: dynamic = nodesOrRoot[i]
            if (item !is JsDomNode) {
                throwJsParseError(
                    HtmlParseException(
                        "Expected DomNode at index $i",
                        code = "ERR_HTMLPARSER_INVALID_NODE"
                    )
                )
            }
            out.add((item as JsDomNode).raw)
        }
        return out
    }
    throwJsParseError(
        HtmlParseException(
            "Expected a DomNode or DomNode[]",
            code = "ERR_HTMLPARSER_INVALID_NODE"
        )
    )
}
