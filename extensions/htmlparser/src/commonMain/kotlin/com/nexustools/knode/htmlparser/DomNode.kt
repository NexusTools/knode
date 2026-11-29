package com.nexustools.knode.htmlparser

/**
 * Base DOM node compatible with `domhandler`, maintaining doubly-linked sibling pointers
 * ([prev], [next]), [parent] linkage, and optional source offsets ([startIndex], [endIndex]).
 */
abstract class DomNode {
    abstract val type: DomNodeType

    var parent: DomNode? = null
    var prev: DomNode? = null
    var next: DomNode? = null
    var startIndex: Int? = null
    var endIndex: Int? = null

    open val childNodes: List<DomNode>
        get() = emptyList()

    internal open fun mutableChildrenOrNull(): MutableList<DomNode>? = null

    /**
     * Creates a shallow or deep copy of this node (detached from parent/siblings).
     */
    abstract fun cloneNode(recursive: Boolean = false): DomNode

    internal companion object {
        fun cloneChildrenInto(target: DomNode, sourceChildren: List<DomNode>, targetChildren: MutableList<DomNode>) {
            var previous: DomNode? = null
            for (child in sourceChildren) {
                val cloned = child.cloneNode(recursive = true)
                cloned.parent = target
                cloned.prev = previous
                if (previous != null) {
                    previous.next = cloned
                }
                previous = cloned
                targetChildren.add(cloned)
            }
        }
    }
}
