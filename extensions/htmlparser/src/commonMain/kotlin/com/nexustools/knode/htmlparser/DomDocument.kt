package com.nexustools.knode.htmlparser

/**
 * Root document container node (`type = DomNodeType.ROOT`) holding top-level DOM nodes.
 */
class DomDocument(
    val children: MutableList<DomNode> = mutableListOf()
) : DomNode() {
    override val type: DomNodeType
        get() = DomNodeType.ROOT

    override val childNodes: List<DomNode>
        get() = children

    override fun mutableChildrenOrNull(): MutableList<DomNode> = children

    override fun cloneNode(recursive: Boolean): DomDocument {
        val copy = DomDocument()
        copy.startIndex = startIndex
        copy.endIndex = endIndex
        if (recursive) {
            cloneChildrenInto(copy, children, copy.children)
        }
        return copy
    }
}
