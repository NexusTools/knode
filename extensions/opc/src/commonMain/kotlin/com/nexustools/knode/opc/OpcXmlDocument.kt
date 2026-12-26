package com.nexustools.knode.opc

/**
 * Root XML document carrying declaration metadata and a root [OpcXmlElement].
 */
data class OpcXmlDocument(
    val root: OpcXmlElement,
    val version: String = "1.0",
    val encoding: String = "UTF-8",
    val standalone: String? = "yes"
) {
    fun toXmlString(indent: Int = 2, includeDeclaration: Boolean = true): String =
        OpcXmlCodec.stringify(this, indent = indent, includeDeclaration = includeDeclaration)
}
