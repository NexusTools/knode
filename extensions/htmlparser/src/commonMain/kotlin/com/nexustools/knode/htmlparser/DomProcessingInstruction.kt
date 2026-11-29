package com.nexustools.knode.htmlparser

/**
 * Processing instruction / declaration node (`type = DomNodeType.DIRECTIVE`), covering
 * `<!DOCTYPE ...>` (`name = "!doctype"`) and `<?xml ...?>` (`name = "?xml"`).
 */
class DomProcessingInstruction(
    val name: String,
    var data: String
) : DomNode() {
    override val type: DomNodeType
        get() = DomNodeType.DIRECTIVE

    override fun cloneNode(recursive: Boolean): DomProcessingInstruction =
        DomProcessingInstruction(name, data).also {
            it.startIndex = startIndex
            it.endIndex = endIndex
        }
}
