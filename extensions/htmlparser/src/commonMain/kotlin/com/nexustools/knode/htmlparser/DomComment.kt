package com.nexustools.knode.htmlparser

/**
 * Comment node (`type = DomNodeType.COMMENT`) storing raw comment [data] between `<!--` and `-->`.
 */
class DomComment(
    var data: String
) : DomNode() {
    override val type: DomNodeType
        get() = DomNodeType.COMMENT

    override fun cloneNode(recursive: Boolean): DomComment = DomComment(data).also {
        it.startIndex = startIndex
        it.endIndex = endIndex
    }
}
