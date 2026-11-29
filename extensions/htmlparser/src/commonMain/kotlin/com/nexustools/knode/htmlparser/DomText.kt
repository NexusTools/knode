package com.nexustools.knode.htmlparser

/**
 * Text leaf node (`type = DomNodeType.TEXT`) storing decoded character [data].
 */
class DomText(
    var data: String
) : DomNode() {
    override val type: DomNodeType
        get() = DomNodeType.TEXT

    override fun cloneNode(recursive: Boolean): DomText = DomText(data).also {
        it.startIndex = startIndex
        it.endIndex = endIndex
    }
}
