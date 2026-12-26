package com.nexustools.knode.ast.lex

import com.nexustools.knode.ast.model.AstException

/**
 * Fluent builder for [LexRouteTable] validating contiguous context coverage and `0..127` route IDs.
 */
class LexRouteTableBuilder(
    private val contextCount: Int
) {
    private val configured = BooleanArray(contextCount.coerceAtLeast(0))
    private val table = ByteArray(contextCount.coerceAtLeast(0) shl 8)
    private val nonLatin1Routes = ByteArray(contextCount.coerceAtLeast(0))

    init {
        if (contextCount <= 0) {
            throw AstException(
                "LexRouteTableBuilder contextCount must be positive, got $contextCount",
                code = "AST_INVALID_ROUTE_TABLE"
            )
        }
    }

    fun context(id: Int, block: ContextBuilder.() -> Unit): LexRouteTableBuilder {
        if (id < 0 || id >= contextCount) {
            throw AstException(
                "Context ID $id out of bounds 0..${contextCount - 1}",
                code = "AST_INVALID_ROUTE_CONTEXT"
            )
        }
        if (configured[id]) {
            throw AstException(
                "Duplicate configuration for lexer context $id",
                code = "AST_DUPLICATE_ROUTE_CONTEXT"
            )
        }
        val ctxBuilder = ContextBuilder()
        ctxBuilder.block()
        ctxBuilder.writeInto(id, table, nonLatin1Routes)
        configured[id] = true
        return this
    }

    fun build(): LexRouteTable {
        for (i in 0 until contextCount) {
            if (!configured[i]) {
                throw AstException(
                    "Missing route configuration for lexer context $i",
                    code = "AST_MISSING_ROUTE_CONTEXT"
                )
            }
        }
        return LexRouteTable(contextCount, table.copyOf(), nonLatin1Routes.copyOf())
    }

    /**
     * Per-context route assignment DSL backing [LexRouteTableBuilder.context].
     */
    class ContextBuilder internal constructor() {
        private val explicit = IntArray(256) { -1 }
        private var defaultRoute: Int = -1
        private var nonLatin1Route: Int = -1

        fun route(ch: Char, routeId: Int) {
            validateRouteId(routeId)
            val code = ch.code
            if (code >= 256) {
                throw AstException(
                    "Char route code $code must be < 256 (use nonLatin1 for >= 256)",
                    code = "AST_INVALID_ROUTE_CHAR"
                )
            }
            explicit[code] = routeId
        }

        fun route(range: CharRange, routeId: Int) {
            validateRouteId(routeId)
            for (ch in range) {
                val code = ch.code
                if (code >= 256) {
                    throw AstException(
                        "Char range contains code $code >= 256",
                        code = "AST_INVALID_ROUTE_CHAR"
                    )
                }
                explicit[code] = routeId
            }
        }

        fun route(chars: String, routeId: Int) {
            validateRouteId(routeId)
            for (i in 0 until chars.length) {
                val code = chars[i].code
                if (code >= 256) {
                    throw AstException(
                        "Char string contains code $code >= 256",
                        code = "AST_INVALID_ROUTE_CHAR"
                    )
                }
                explicit[code] = routeId
            }
        }

        fun default(routeId: Int) {
            validateRouteId(routeId)
            defaultRoute = routeId
        }

        fun nonLatin1(routeId: Int) {
            validateRouteId(routeId)
            nonLatin1Route = routeId
        }

        internal fun writeInto(contextId: Int, table: ByteArray, nonLatin1Routes: ByteArray) {
            val base = contextId shl 8
            for (c in 0 until 256) {
                val r = if (explicit[c] >= 0) explicit[c] else defaultRoute
                if (r < 0) {
                    throw AstException(
                        "Context $contextId has unset route for char code $c and no default route",
                        code = "AST_MISSING_DEFAULT_ROUTE"
                    )
                }
                table[base or c] = r.toByte()
            }
            val nl = if (nonLatin1Route >= 0) nonLatin1Route else defaultRoute
            if (nl < 0) {
                throw AstException(
                    "Context $contextId has no nonLatin1 or default route",
                    code = "AST_MISSING_NON_LATIN1_ROUTE"
                )
            }
            nonLatin1Routes[contextId] = nl.toByte()
        }

        private fun validateRouteId(routeId: Int) {
            if (routeId !in 0..127) {
                throw AstException(
                    "Route ID $routeId must be in 0..127",
                    code = "AST_INVALID_ROUTE_ID"
                )
            }
        }
    }
}
