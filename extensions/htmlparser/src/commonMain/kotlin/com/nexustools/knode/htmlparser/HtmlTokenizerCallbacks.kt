package com.nexustools.knode.htmlparser

/**
 * Internal low-level token callback contract between [HtmlTokenizer] and [HtmlParser].
 */
internal interface HtmlTokenizerCallbacks {
    fun onText(data: String, startIndex: Int, endIndex: Int)
    fun onOpenTagName(name: String, startIndex: Int, endIndex: Int)
    fun onOpenTagEnd(endIndex: Int)
    fun onSelfClosingTag(endIndex: Int)
    fun onCloseTag(name: String, startIndex: Int, endIndex: Int)
    fun onAttribName(name: String, startIndex: Int)
    fun onAttribData(data: String)
    fun onAttribEnd(quote: String?, endIndex: Int)
    fun onDeclaration(data: String, startIndex: Int, endIndex: Int)
    fun onProcessingInstruction(data: String, startIndex: Int, endIndex: Int)
    fun onComment(data: String, startIndex: Int)
    fun onCommentEnd(endIndex: Int)
    fun onCdataStart(startIndex: Int)
    fun onCdataEnd(endIndex: Int)
    fun onEnd()
}
