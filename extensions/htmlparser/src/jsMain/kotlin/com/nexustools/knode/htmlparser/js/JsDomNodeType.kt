@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.htmlparser.DomNodeType

/**
 * Node kinds produced by [JsDomHandler] and queried via [JsDomUtils.getElementsByTagType].
 */
@JsExport
@JsName("DomNodeType")
enum class JsDomNodeType {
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

internal fun DomNodeType.toJsNodeType(): JsDomNodeType = when (this) {
    DomNodeType.ROOT -> JsDomNodeType.ROOT
    DomNodeType.TEXT -> JsDomNodeType.TEXT
    DomNodeType.DIRECTIVE -> JsDomNodeType.DIRECTIVE
    DomNodeType.COMMENT -> JsDomNodeType.COMMENT
    DomNodeType.SCRIPT -> JsDomNodeType.SCRIPT
    DomNodeType.STYLE -> JsDomNodeType.STYLE
    DomNodeType.TAG -> JsDomNodeType.TAG
    DomNodeType.CDATA -> JsDomNodeType.CDATA
    DomNodeType.DOCTYPE -> JsDomNodeType.DOCTYPE
}

internal fun JsDomNodeType.toCommonNodeType(): DomNodeType = when (this) {
    JsDomNodeType.ROOT -> DomNodeType.ROOT
    JsDomNodeType.TEXT -> DomNodeType.TEXT
    JsDomNodeType.DIRECTIVE -> DomNodeType.DIRECTIVE
    JsDomNodeType.COMMENT -> DomNodeType.COMMENT
    JsDomNodeType.SCRIPT -> DomNodeType.SCRIPT
    JsDomNodeType.STYLE -> DomNodeType.STYLE
    JsDomNodeType.TAG -> DomNodeType.TAG
    JsDomNodeType.CDATA -> DomNodeType.CDATA
    JsDomNodeType.DOCTYPE -> DomNodeType.DOCTYPE
}
