package com.nexustools.knode.htmlparser

/**
 * Node kinds produced by [DomHandler] and queried via [DomUtils.getElementsByTagType].
 */
enum class DomNodeType {
    ROOT,
    TEXT,
    DIRECTIVE,
    COMMENT,
    SCRIPT,
    STYLE,
    TAG,
    CDATA,
    DOCTYPE
}
