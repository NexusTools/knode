package com.nexustools.knode.ast.lex

import com.nexustools.knode.ast.model.AstException

/**
 * 64-bit token terminator bitmask helpers for zero-allocation recovery/synchronization sets.
 */
object TerminatorMask {
    const val NONE: Long = 0L

    fun bit(ordinal: Int): Long {
        if (ordinal < 0 || ordinal >= 64) {
            throw AstException(
                "TerminatorMask bit ordinal $ordinal out of bounds 0..63",
                code = "AST_INVALID_MASK_BIT"
            )
        }
        return 1L shl ordinal
    }

    fun contains(mask: Long, bit: Int): Boolean =
        bit in 0..63 && (mask and (1L shl bit)) != 0L

    fun union(a: Long, b: Long): Long = a or b

    fun union(a: Long, b: Long, c: Long): Long = a or b or c

    fun unionAll(vararg masks: Long): Long {
        var acc = 0L
        for (m in masks) {
            acc = acc or m
        }
        return acc
    }

    fun of(vararg bits: Int): Long {
        var acc = 0L
        for (b in bits) {
            acc = acc or bit(b)
        }
        return acc
    }

    fun without(mask: Long, bit: Int): Long =
        if (bit in 0..63) mask and (1L shl bit).inv() else mask

    fun intersects(a: Long, b: Long): Boolean = (a and b) != 0L
}
