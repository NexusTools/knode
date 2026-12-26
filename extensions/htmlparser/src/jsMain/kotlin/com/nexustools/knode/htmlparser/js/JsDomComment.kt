@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.htmlparser.DomComment
import com.nexustools.knode.htmlparser.DomNode

/**
 * Comment node (`type = DomNodeType.COMMENT`) storing raw comment [data] between `<!--` and `-->`.
 */
@JsExport
@JsName("DomComment")
class JsDomComment(data: String) : JsDomNode() {
    @JsExport.Ignore
    val rawComment: DomComment = consumePendingRawNode<DomComment>() ?: DomComment(data)

    @JsExport.Ignore
    override val raw: DomNode
        get() = rawComment

    init {
        register(rawComment, this)
    }

    var data: String
        get() = rawComment.data
        set(value) {
            rawComment.data = value
        }

    override val type: JsDomNodeType
        get() = JsDomNodeType.COMMENT
}
