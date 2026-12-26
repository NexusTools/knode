package com.nexustools.knode.ast.lex

import com.nexustools.knode.ast.model.AstException

/**
 * Immutable 256-entry-per-context jump-table routing map for context-driven lexer dispatch.
 *
 * Route IDs are byte-encoded integers in `0..127` indexed by `(context shl 8) or ch.code`
 * for Latin-1 characters (`code < 256`), with per-context fallback routes for non-Latin-1 input.
 */
class LexRouteTable internal constructor(
    val contextCount: Int,
    private val table: ByteArray,
    private val nonLatin1Routes: ByteArray
) {
    init {
        if (contextCount <= 0) {
            throw AstException(
                "LexRouteTable contextCount must be positive, got $contextCount",
                code = "AST_INVALID_ROUTE_TABLE"
            )
        }
        val expectedSize = contextCount shl 8
        if (table.size != expectedSize) {
            throw AstException(
                "LexRouteTable size ${table.size} does not match expected $expectedSize",
                code = "AST_INVALID_ROUTE_TABLE"
            )
        }
        if (nonLatin1Routes.size != contextCount) {
            throw AstException(
                "nonLatin1Routes size ${nonLatin1Routes.size} does not match contextCount $contextCount",
                code = "AST_INVALID_ROUTE_TABLE"
            )
        }
        for (i in 0 until table.size) {
            val v = table[i].toInt()
            if (v !in 0..127) {
                throw AstException(
                    "Route ID $v out of 0..127 range at table index $i",
                    code = "AST_INVALID_ROUTE_ID"
                )
            }
        }
        for (i in 0 until nonLatin1Routes.size) {
            val v = nonLatin1Routes[i].toInt()
            if (v !in 0..127) {
                throw AstException(
                    "Non-Latin-1 route ID $v out of 0..127 range for context $i",
                    code = "AST_INVALID_ROUTE_ID"
                )
            }
        }
    }

    fun raw(): ByteArray = table

    fun rawNonLatin1(): ByteArray = nonLatin1Routes

    inline fun routeOf(context: Int, ch: Char): Int {
        val c = ch.code
        return if (c < 256) raw()[(context shl 8) or c].toInt() else rawNonLatin1()[context].toInt()
    }
}
