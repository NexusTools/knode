package com.nexustools.knode.ast.lex

import com.nexustools.knode.ast.model.AstException

/**
 * Immutable equivalence-class-compressed DFA for zero-allocation single-pass keyword recognition.
 *
 * State `0` is [DEAD] (all outgoing transitions return `0`) and state `1` is [START].
 */
class KeywordDfa internal constructor(
    val classCount: Int,
    private val charClass: ByteArray,
    private val trans: ShortArray,
    private val accept: IntArray
) {
    init {
        if (classCount <= 0 || classCount > 256) {
            throw AstException(
                "KeywordDfa classCount must be in 1..256, got $classCount",
                code = "AST_INVALID_KEYWORD_DFA"
            )
        }
        if (charClass.size != 256) {
            throw AstException(
                "KeywordDfa charClass table must have 256 entries, got ${charClass.size}",
                code = "AST_INVALID_KEYWORD_DFA"
            )
        }
        if (accept.size < 2 || trans.size != accept.size * classCount) {
            throw AstException(
                "KeywordDfa transition table size ${trans.size} mismatch for ${accept.size} states x $classCount classes",
                code = "AST_INVALID_KEYWORD_DFA"
            )
        }
    }

    fun rawCharClass(): ByteArray = charClass

    fun rawTrans(): ShortArray = trans

    fun rawAccept(): IntArray = accept

    inline fun step(state: Int, c: Int): Int {
        if (c ushr 8 != 0) return DEAD
        val cls = rawCharClass()[c].toInt() and 0xFF
        return rawTrans()[state * classCount + cls].toInt()
    }

    inline fun acceptOr(state: Int, defaultKind: Int): Int {
        val k = rawAccept()[state]
        return if (k >= 0) k else defaultKind
    }

    companion object {
        const val DEAD: Int = 0
        const val START: Int = 1
    }
}
