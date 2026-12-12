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
    private var treeBuilder: Html5TreeBuilder? = if (!options.xmlMode) {
        Html5TreeBuilder(root, options)
    } else {
        null
    }

    override fun onParserInit(parser: HtmlParser) {
        this.parser = parser
        treeBuilder?.bindParser(parser)
    }

    override fun onReset() {
        root.children.clear()
        tagStack.clear()
        tagStack.add(root)
        lastNode = null
        done = false
        treeBuilder?.resetState()
    }

    override fun onEnd() {
        if (done) return
        done = true
        treeBuilder?.onEnd()
        parser = null
        callback?.invoke(null, root.children)
    }

    override fun onError(error: Throwable) {
        callback?.invoke(error, root.children)
    }

    override fun onOpenTag(name: String, attribs: Map<String, String>, isImplied: Boolean) {
        val tb = treeBuilder
        if (tb != null) {
            tb.onOpenTag(name, attribs)
            return
        }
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
        val tb = treeBuilder
        if (tb != null) {
            tb.onCloseTag(name, isImplied)
            return
        }
        if (tagStack.size > 1) {
            val closed = tagStack.removeAt(tagStack.lastIndex)
            if (options.withEndIndices) {
                closed.endIndex = parser?.endIndex
            }
        }
        lastNode = null
    }

    override fun onText(data: String) {
        val tb = treeBuilder
        if (tb != null) {
            tb.onText(data)
            return
        }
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
        val tb = treeBuilder
        if (tb != null) {
            tb.onComment(data)
            return
        }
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
        val tb = treeBuilder
        if (tb != null) {
            tb.onCommentEnd()
            return
        }
        val commentNode = lastNode as? DomComment
        if (commentNode != null && options.withEndIndices) {
            commentNode.endIndex = parser?.endIndex
        }
        lastNode = null
    }

    override fun onCdataStart() {
        val tb = treeBuilder
        if (tb != null) {
            tb.onCdataStart()
            return
        }
        val cdata = DomCdata()
        if (options.withStartIndices) {
            cdata.startIndex = parser?.startIndex
        }
        addNode(cdata)
        tagStack.add(cdata)
    }

    override fun onCdataEnd() {
        val tb = treeBuilder
        if (tb != null) {
            tb.onCdataEnd()
            return
        }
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
        val tb = treeBuilder
        if (tb != null) {
            tb.onProcessingInstruction(name, data)
            return
        }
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

        /**
         * Parses an HTML or XML fragment relative to a WHATWG context element ([contextTag] and
         * optional [contextNamespace]), returning detached top-level DOM nodes.
         */
        fun parseFragment(
            html: String,
            contextTag: String? = null,
            contextNamespace: String? = null,
            options: HtmlParserOptions = HtmlParserOptions()
        ): List<DomNode> {
            val handler = DomHandler(options)
            if (!options.xmlMode) {
                handler.treeBuilder = Html5TreeBuilder(
                    root = handler.root,
                    options = options,
                    isFragment = true,
                    fragmentContextTag = contextTag,
                    fragmentContextNamespace = contextNamespace
                )
            }
            val parser = HtmlParser(handler, options)
            parser.parseComplete(html)
            val out = handler.root.children.toList()
            for (node in out) {
                node.parent = null
            }
            handler.root.children.clear()
            return out
        }
    }
}
