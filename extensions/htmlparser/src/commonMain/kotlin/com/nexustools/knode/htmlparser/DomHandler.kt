package com.nexustools.knode.htmlparser

/**
 * Streaming [HtmlHandler] constructing a `domhandler`-compatible [DomDocument] tree with
 * parent/child/prev/next pointers and optional [HtmlParserOptions.withStartIndices] /
 * [HtmlParserOptions.withEndIndices] tracking.
 */
class DomHandler(
    private val options: HtmlParserOptions = HtmlParserOptions(),
    private val callback: ((Throwable?, List<DomNode>) -> Unit)? = null
) : HtmlHandler {
    val root: DomDocument = DomDocument()
    val dom: List<DomNode>
        get() = root.children

    private val tagStack = mutableListOf<DomNode>(root)
    private var lastNode: DomNode? = null
    private var parser: HtmlParser? = null
    private var done: Boolean = false

    override fun onParserInit(parser: HtmlParser) {
        this.parser = parser
    }

    override fun onReset() {
        root.children.clear()
        tagStack.clear()
        tagStack.add(root)
        lastNode = null
        done = false
    }

    override fun onEnd() {
        if (done) return
        done = true
        parser = null
        callback?.invoke(null, root.children)
    }

    override fun onError(error: Throwable) {
        callback?.invoke(error, root.children)
    }

    override fun onOpenTag(name: String, attribs: Map<String, String>, isImplied: Boolean) {
        val element = DomElement(
            name = name,
            attribs = LinkedHashMap(attribs)
        )
        if (options.withStartIndices) {
            element.startIndex = parser?.startIndex
        }
        addNode(element)
        tagStack.add(element)
    }

    override fun onCloseTag(name: String, isImplied: Boolean) {
        if (tagStack.size > 1) {
            val closed = tagStack.removeAt(tagStack.lastIndex)
            if (options.withEndIndices) {
                closed.endIndex = parser?.endIndex
            }
        }
        lastNode = null
    }

    override fun onText(data: String) {
        val currentParent = tagStack.lastOrNull() ?: root
        val existing = lastNode as? DomText
        if (existing != null && existing.parent === currentParent) {
            existing.data += data
            if (options.withEndIndices) {
                existing.endIndex = parser?.endIndex
            }
            return
        }
        val textNode = DomText(data)
        if (options.withStartIndices) {
            textNode.startIndex = parser?.startIndex
        }
        if (options.withEndIndices) {
            textNode.endIndex = parser?.endIndex
        }
        addNode(textNode)
        lastNode = textNode
    }

    override fun onComment(data: String) {
        val currentParent = tagStack.lastOrNull() ?: root
        val existing = lastNode as? DomComment
        if (existing != null && existing.parent === currentParent) {
            existing.data += data
            return
        }
        val commentNode = DomComment(data)
        if (options.withStartIndices) {
            commentNode.startIndex = parser?.startIndex
        }
        addNode(commentNode)
        lastNode = commentNode
    }

    override fun onCommentEnd() {
        val commentNode = lastNode as? DomComment
        if (commentNode != null && options.withEndIndices) {
            commentNode.endIndex = parser?.endIndex
        }
        lastNode = null
    }

    override fun onCdataStart() {
        val cdata = DomCdata()
        if (options.withStartIndices) {
            cdata.startIndex = parser?.startIndex
        }
        addNode(cdata)
        tagStack.add(cdata)
    }

    override fun onCdataEnd() {
        val cdata = tagStack.lastOrNull() as? DomCdata
        if (cdata != null) {
            tagStack.removeAt(tagStack.lastIndex)
            if (options.withEndIndices) {
                cdata.endIndex = parser?.endIndex
            }
        }
        lastNode = null
    }

    override fun onProcessingInstruction(name: String, data: String) {
        val node = DomProcessingInstruction(name, data)
        if (options.withStartIndices) {
            node.startIndex = parser?.startIndex
        }
        if (options.withEndIndices) {
            node.endIndex = parser?.endIndex
        }
        addNode(node)
    }

    private fun addNode(node: DomNode) {
        val parentNode = tagStack.lastOrNull() ?: root
        val siblings = parentNode.mutableChildrenOrNull()
            ?: throw HtmlParseException(
                "DOM node of type ${parentNode.type} cannot accept child nodes",
                code = "ERR_HTMLPARSER_DOM_PARENT"
            )
        val previous = siblings.lastOrNull()
        if (previous != null) {
            previous.next = node
            node.prev = previous
        } else {
            node.prev = null
        }
        node.next = null
        node.parent = parentNode
        siblings.add(node)
        lastNode = null
    }

    companion object {
        /**
         * Parses a complete HTML or XML string into a [DomDocument] tree.
         */
        fun parseDocument(
            html: String,
            options: HtmlParserOptions = HtmlParserOptions()
        ): DomDocument {
            val handler = DomHandler(options)
            val parser = HtmlParser(handler, options)
            parser.parseComplete(html)
            return handler.root
        }
    }
}
