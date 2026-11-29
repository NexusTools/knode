package com.nexustools.knode.htmlparser

/**
 * Element node (`type = TAG`, `SCRIPT`, or `STYLE`) carrying tag [name], ordered [attribs],
 * and child nodes [children].
 */
class DomElement(
    val name: String,
    val attribs: MutableMap<String, String> = linkedMapOf(),
    val children: MutableList<DomNode> = mutableListOf(),
    override val type: DomNodeType = defaultTypeForName(name)
) : DomNode() {
    override val childNodes: List<DomNode>
        get() = children

    override fun mutableChildrenOrNull(): MutableList<DomNode> = children

    override fun cloneNode(recursive: Boolean): DomElement {
        val copy = DomElement(
            name = name,
            attribs = LinkedHashMap(attribs),
            type = type
        )
        copy.startIndex = startIndex
        copy.endIndex = endIndex
        if (recursive) {
            cloneChildrenInto(copy, children, copy.children)
        }
        return copy
    }

    companion object {
        internal fun defaultTypeForName(tagName: String): DomNodeType = when {
            tagName.equals("script", ignoreCase = true) -> DomNodeType.SCRIPT
            tagName.equals("style", ignoreCase = true) -> DomNodeType.STYLE
            else -> DomNodeType.TAG
        }
    }
}
