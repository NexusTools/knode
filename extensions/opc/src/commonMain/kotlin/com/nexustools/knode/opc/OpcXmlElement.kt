package com.nexustools.knode.opc

/**
 * XML element node used by [OpcXmlDocument] and [OpcXmlCodec].
 */
class OpcXmlElement(
    val tagName: String,
    attributes: Map<String, String> = emptyMap(),
    children: List<OpcXmlElement> = emptyList(),
    var textContent: String = ""
) {
    val attributes: LinkedHashMap<String, String> = LinkedHashMap(attributes)
    val children: MutableList<OpcXmlElement> = children.toMutableList()

    fun attr(name: String): String? = attributes[name]

    fun setAttr(name: String, value: String): OpcXmlElement {
        attributes[name] = value
        return this
    }

    fun removeAttr(name: String): String? = attributes.remove(name)

    fun addChild(child: OpcXmlElement): OpcXmlElement {
        children.add(child)
        return this
    }

    fun firstChild(tag: String): OpcXmlElement? =
        children.firstOrNull { it.tagName == tag }

    fun childrenNamed(tag: String): List<OpcXmlElement> =
        children.filter { it.tagName == tag }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OpcXmlElement) return false
        return tagName == other.tagName &&
            attributes == other.attributes &&
            children == other.children &&
            textContent == other.textContent
    }

    override fun hashCode(): Int {
        var result = tagName.hashCode()
        result = 31 * result + attributes.hashCode()
        result = 31 * result + children.hashCode()
        result = 31 * result + textContent.hashCode()
        return result
    }

    override fun toString(): String = OpcXmlCodec.stringifyElement(this, indent = 0)
}
