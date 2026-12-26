package com.nexustools.knode.ast.syntax

import com.nexustools.knode.ast.model.AstException
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

/**
 * Opt-in flat `IntArray`-arena lossless Concrete Syntax Tree (CST).
 */
class SyntaxTree internal constructor(
    val nodeCount: Int,
    private val nodeKinds: IntArray,
    private val starts: IntArray,
    private val ends: IntArray,
    private val firstChild: IntArray,
    private val nextSibling: IntArray,
    private val parent: IntArray,
    private val flags: IntArray
) {
    fun kindAt(nodeId: Int): Int {
        checkNodeId(nodeId)
        return nodeKinds[nodeId]
    }

    fun startAt(nodeId: Int): Int {
        checkNodeId(nodeId)
        return starts[nodeId]
    }

    fun endAt(nodeId: Int): Int {
        checkNodeId(nodeId)
        return ends[nodeId]
    }

    fun rangeAt(nodeId: Int): TextRange {
        checkNodeId(nodeId)
        return TextRange.of(starts[nodeId], ends[nodeId])
    }

    fun firstChildAt(nodeId: Int): Int {
        checkNodeId(nodeId)
        return firstChild[nodeId]
    }

    fun nextSiblingAt(nodeId: Int): Int {
        checkNodeId(nodeId)
        return nextSibling[nodeId]
    }

    fun parentAt(nodeId: Int): Int {
        checkNodeId(nodeId)
        return parent[nodeId]
    }

    fun flagsAt(nodeId: Int): Int {
        checkNodeId(nodeId)
        return flags[nodeId]
    }

    fun childCount(nodeId: Int): Int {
        checkNodeId(nodeId)
        var count = 0
        var child = firstChild[nodeId]
        while (child != NO_NODE) {
            count++
            child = nextSibling[child]
        }
        return count
    }

    fun childrenOf(nodeId: Int): IntArray {
        val count = childCount(nodeId)
        if (count == 0) return IntArray(0)
        val out = IntArray(count)
        var idx = 0
        var child = firstChild[nodeId]
        while (child != NO_NODE) {
            out[idx++] = child
            child = nextSibling[child]
        }
        return out
    }

    inline fun forEachChild(nodeId: Int, action: (Int) -> Unit) {
        var child = firstChildAt(nodeId)
        while (child != NO_NODE) {
            action(child)
            child = nextSiblingAt(child)
        }
    }

    fun nodeAtOffset(offset: Int, rootId: Int = 0): Int {
        if (nodeCount == 0) return NO_NODE
        checkNodeId(rootId)
        if (offset < starts[rootId] || offset >= ends[rootId]) {
            return NO_NODE
        }
        var current = rootId
        while (true) {
            var matchedChild = NO_NODE
            var child = firstChild[current]
            while (child != NO_NODE) {
                if (offset >= starts[child] && offset < ends[child]) {
                    matchedChild = child
                    break
                }
                child = nextSibling[child]
            }
            if (matchedChild == NO_NODE) {
                return current
            }
            current = matchedChild
        }
    }

    fun sliceNodeText(nodeId: Int, doc: SourceDocument): String =
        sliceNodeText(nodeId, doc.text)

    fun sliceNodeText(nodeId: Int, text: String): String {
        checkNodeId(nodeId)
        val s = starts[nodeId]
        val e = ends[nodeId]
        if (s < 0 || e > text.length || s > e) {
            throw AstException(
                "SyntaxTree node $nodeId range ($s, $e) out of bounds for text length ${text.length}",
                code = "AST_RANGE_OUT_OF_BOUNDS"
            )
        }
        return text.substring(s, e)
    }

    private fun checkNodeId(nodeId: Int) {
        if (nodeId < 0 || nodeId >= nodeCount) {
            throw AstException(
                "SyntaxTree nodeId $nodeId out of bounds 0..${nodeCount - 1}",
                code = "AST_SYNTAX_NODE_OUT_OF_BOUNDS"
            )
        }
    }

    companion object {
        const val NO_NODE: Int = -1
    }
}
