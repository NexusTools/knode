package com.nexustools.knode.ast.lex

/**
 * Packs and unpacks left/right binding power pairs for Pratt expression parsers into a single `Int`.
 */
object PrattPrecedence {
    const val NONE: Int = 0

    fun pack(leftBp: Int, rightBp: Int): Int =
        (leftBp shl 16) or (rightBp and 0xFFFF)

    fun left(packed: Int): Int =
        packed ushr 16

    fun right(packed: Int): Int =
        packed and 0xFFFF

    fun leftAssoc(bp: Int): Int = pack(bp, bp + 1)

    fun rightAssoc(bp: Int): Int = pack(bp, bp)
}
