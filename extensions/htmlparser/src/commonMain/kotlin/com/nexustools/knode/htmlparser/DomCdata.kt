package com.nexustools.knode.htmlparser

/**
 * CDATA section container node (`type = DomNodeType.CDATA`) holding unescaped text [children].
 */
class DomCdata(
    val children: MutableList<DomNode> = mutableListOf()
) : DomNode() {
    override val type: DomNodeType
        get() = DomNodeType.CDATA

    override val childNodes: List<DomNode>
        get() = children

    override fun mutableChildrenOrNull(): MutableList<DomNode> = children

    override fun cloneNode(recursive: Boolean): DomCdata {
        val copy = DomCdata()
        copy.startIndex = startIndex
        copy.endIndex = endIndex
        if (recursive) {
            cloneChildrenInto(copy, children, copy.children)
        }
        return copy
    }
}
