package com.nexustools.knode.ast.syntax

import com.nexustools.knode.ast.model.AstException

/**
 * Arena builder constructing a flat [SyntaxTree] using an explicit primitive open-node stack.
 */
class SyntaxTreeBuilder(initialCapacity: Int = 64) {
    private var capacity: Int = initialCapacity.coerceAtLeast(16)
    private var nodeKinds: IntArray = IntArray(capacity)
    private var starts: IntArray = IntArray(capacity)
    private var ends: IntArray = IntArray(capacity)
    private var firstChild: IntArray = IntArray(capacity) { SyntaxTree.NO_NODE }
    private var lastChild: IntArray = IntArray(capacity) { SyntaxTree.NO_NODE }
    private var nextSibling: IntArray = IntArray(capacity) { SyntaxTree.NO_NODE }
    private var parent: IntArray = IntArray(capacity) { SyntaxTree.NO_NODE }
    private var flags: IntArray = IntArray(capacity)

    private var openStack: IntArray = IntArray(32)
    private var stackDepth: Int = 0

    var nodeCount: Int = 0
        private set

    fun startNode(kind: Int, startOffset: Int, nodeFlags: Int = 0): Int {
        if (startOffset < 0) {
            throw AstException(
                "SyntaxTree startOffset must be non-negative, got $startOffset",
                code = "AST_INVALID_RANGE"
            )
        }
        val id = allocateNode(kind, startOffset, startOffset, nodeFlags)
        linkToCurrentParent(id)
        pushStack(id)
        return id
    }

    fun finishNode(endOffset: Int): Int {
        if (stackDepth == 0) {
            throw AstException(
                "Cannot finishNode: syntax tree stack is empty",
                code = "AST_SYNTAX_STACK_UNDERFLOW"
            )
        }
        val id = openStack[--stackDepth]
        if (endOffset < starts[id]) {
            throw AstException(
                "SyntaxTree node $id endOffset ($endOffset) < startOffset (${starts[id]})",
                code = "AST_INVALID_RANGE"
            )
        }
        ends[id] = endOffset
        return id
    }

    fun addLeaf(kind: Int, startOffset: Int, endOffset: Int, nodeFlags: Int = 0): Int {
        if (startOffset < 0 || endOffset < startOffset) {
            throw AstException(
                "Invalid SyntaxTree leaf range ($startOffset, $endOffset)",
                code = "AST_INVALID_RANGE"
            )
        }
        val id = allocateNode(kind, startOffset, endOffset, nodeFlags)
        linkToCurrentParent(id)
        return id
    }

    fun build(): SyntaxTree {
        if (stackDepth != 0) {
            throw AstException(
                "Cannot build SyntaxTree with $stackDepth unclosed node(s) on stack",
                code = "AST_UNCLOSED_SYNTAX_NODE"
            )
        }
        return SyntaxTree(
            nodeCount = nodeCount,
            nodeKinds = nodeKinds.copyOf(nodeCount),
            starts = starts.copyOf(nodeCount),
            ends = ends.copyOf(nodeCount),
            firstChild = firstChild.copyOf(nodeCount),
            nextSibling = nextSibling.copyOf(nodeCount),
            parent = parent.copyOf(nodeCount),
            flags = flags.copyOf(nodeCount)
        )
    }

    private fun allocateNode(kind: Int, start: Int, end: Int, nodeFlags: Int): Int {
        val id = nodeCount
        if (id == capacity) {
            val oldCap = capacity
            val newCap = oldCap shl 1
            nodeKinds = nodeKinds.copyOf(newCap)
            starts = starts.copyOf(newCap)
            ends = ends.copyOf(newCap)
            firstChild = firstChild.copyOf(newCap).apply { fill(SyntaxTree.NO_NODE, oldCap, newCap) }
            lastChild = lastChild.copyOf(newCap).apply { fill(SyntaxTree.NO_NODE, oldCap, newCap) }
            nextSibling = nextSibling.copyOf(newCap).apply { fill(SyntaxTree.NO_NODE, oldCap, newCap) }
            parent = parent.copyOf(newCap).apply { fill(SyntaxTree.NO_NODE, oldCap, newCap) }
            flags = flags.copyOf(newCap)
            capacity = newCap
        }
        nodeKinds[id] = kind
        starts[id] = start
        ends[id] = end
        firstChild[id] = SyntaxTree.NO_NODE
        lastChild[id] = SyntaxTree.NO_NODE
        nextSibling[id] = SyntaxTree.NO_NODE
        parent[id] = SyntaxTree.NO_NODE
        flags[id] = nodeFlags
        nodeCount = id + 1
        return id
    }

    private fun linkToCurrentParent(id: Int) {
        if (stackDepth == 0) return
        val parentId = openStack[stackDepth - 1]
        parent[id] = parentId
        val prevLast = lastChild[parentId]
        if (prevLast == SyntaxTree.NO_NODE) {
            firstChild[parentId] = id
        } else {
            nextSibling[prevLast] = id
        }
        lastChild[parentId] = id
    }

    private fun pushStack(id: Int) {
        if (stackDepth == openStack.size) {
            openStack = openStack.copyOf(openStack.size shl 1)
        }
        openStack[stackDepth++] = id
    }
}
