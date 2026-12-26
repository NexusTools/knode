package com.nexustools.knode.ast.lex

import com.nexustools.knode.ast.model.AstException

/**
 * Compiles `(keyword, kind)` pairs into an equivalence-class-compressed [KeywordDfa].
 */
class KeywordDfaBuilder(
    val caseInsensitive: Boolean = false
) {
    private val entries = ArrayList<Pair<String, Int>>(64)
    private val seen = HashSet<String>(64)

    fun add(keyword: String, kind: Int): KeywordDfaBuilder {
        if (keyword.isEmpty()) {
            throw AstException("Keyword must not be empty", code = "AST_INVALID_KEYWORD")
        }
        if (kind < 0) {
            throw AstException("Keyword token kind must be non-negative, got $kind", code = "AST_INVALID_KEYWORD")
        }
        for (i in 0 until keyword.length) {
            if (keyword[i].code >= 256) {
                throw AstException(
                    "Keyword '$keyword' contains non-Latin-1 character code ${keyword[i].code}",
                    code = "AST_INVALID_KEYWORD"
                )
            }
        }
        val normalized = if (caseInsensitive) asciiLower(keyword) else keyword
        if (!seen.add(normalized)) {
            throw AstException(
                "Duplicate keyword '$keyword' in KeywordDfaBuilder",
                code = "AST_DUPLICATE_KEYWORD"
            )
        }
        entries.add(normalized to kind)
        return this
    }

    fun build(): KeywordDfa {
        // State 0 = DEAD, State 1 = START
        val rawTrans = ArrayList<IntArray>(128)
        val acceptList = ArrayList<Int>(128)
        rawTrans.add(IntArray(256)) // state 0: DEAD
        acceptList.add(-1)
        rawTrans.add(IntArray(256)) // state 1: START
        acceptList.add(-1)

        val usedChar = BooleanArray(256)
        for (eIdx in 0 until entries.size) {
            val (kw, kind) = entries[eIdx]
            var st = KeywordDfa.START
            for (i in 0 until kw.length) {
                val c = kw[i].code
                usedChar[c] = true
                if (caseInsensitive && c in 'a'.code..'z'.code) {
                    usedChar[c - 32] = true
                }
                var next = rawTrans[st][c]
                if (next == 0) {
                    next = rawTrans.size
                    rawTrans.add(IntArray(256))
                    acceptList.add(-1)
                    rawTrans[st][c] = next
                    if (caseInsensitive && c in 'a'.code..'z'.code) {
                        rawTrans[st][c - 32] = next
                    }
                }
                st = next
            }
            acceptList[st] = kind
        }

        val stateCount = rawTrans.size
        if (stateCount > Short.MAX_VALUE) {
            throw AstException(
                "KeywordDfa state count $stateCount exceeds Short.MAX_VALUE",
                code = "AST_KEYWORD_DFA_OVERFLOW"
            )
        }

        // Compute character equivalence classes: 0 = unused (always DEAD)
        val charClass = ByteArray(256)
        val classRep = ArrayList<Int>(64)
        classRep.add(-1) // class 0 = unused

        for (c in 0 until 256) {
            if (!usedChar[c]) {
                charClass[c] = 0
                continue
            }
            var matchedCls = -1
            for (cls in 1 until classRep.size) {
                val rep = classRep[cls]
                var same = true
                for (st in 1 until stateCount) {
                    if (rawTrans[st][c] != rawTrans[st][rep]) {
                        same = false
                        break
                    }
                }
                if (same) {
                    matchedCls = cls
                    break
                }
            }
            if (matchedCls < 0) {
                matchedCls = classRep.size
                if (matchedCls >= 256) {
                    throw AstException(
                        "KeywordDfa equivalence class count exceeds 256",
                        code = "AST_KEYWORD_DFA_OVERFLOW"
                    )
                }
                classRep.add(c)
            }
            charClass[c] = matchedCls.toByte()
        }

        val classCount = classRep.size
        val trans = ShortArray(stateCount * classCount)
        for (st in 1 until stateCount) {
            val rowOff = st * classCount
            val row = rawTrans[st]
            for (cls in 1 until classCount) {
                trans[rowOff + cls] = row[classRep[cls]].toShort()
            }
        }
        val accept = IntArray(stateCount) { acceptList[it] }
        return KeywordDfa(classCount, charClass, trans, accept)
    }

    private fun asciiLower(s: String): String {
        var hasUpper = false
        for (i in 0 until s.length) {
            if (s[i] in 'A'..'Z') {
                hasUpper = true
                break
            }
        }
        if (!hasUpper) return s
        val chars = CharArray(s.length)
        for (i in 0 until s.length) {
            val ch = s[i]
            chars[i] = if (ch in 'A'..'Z') (ch.code + 32).toChar() else ch
        }
        return chars.concatToString()
    }
}
