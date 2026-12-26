package com.nexustools.knode.ast.lex

import com.nexustools.knode.ast.model.AstException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.describe
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.it
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val canonicalKeyInternerSuite = jestSuite("CanonicalKeyInterner") {
    describe("canonicalizeSeparatedLower") {
        it("skips leading fromSep and toSep prefixes") {
            val interner = CanonicalKeyInterner()
            expect(interner.canonicalizeSeparatedLower("\\Foo\\Bar")).toBe("foo\$\$bar")
            expect(interner.canonicalizeSeparatedLower("\\\\\\Foo\\Bar")).toBe("foo\$\$bar")
            expect(interner.canonicalizeSeparatedLower("\$\$Foo\$\$Bar")).toBe("foo\$\$bar")
            expect(interner.canonicalizeSeparatedLower("\\\$\$foo\$\$bar")).toBe("foo\$\$bar")
            expect(interner.canonicalizeSeparatedLower("Foo\\Bar")).toBe("foo\$\$bar")
            expect(interner.canonicalizeSeparatedLower("foo\$\$bar")).toBe("foo\$\$bar")
            expect(interner.size).toBe(1)
        }

        it("returns empty string for empty and all-separator inputs") {
            val interner = CanonicalKeyInterner()
            expect(interner.canonicalizeSeparatedLower("")).toBe("")
            expect(interner.canonicalizeSeparatedLower("\\")).toBe("")
            expect(interner.canonicalizeSeparatedLower("\\\\\\")).toBe("")
            expect(interner.canonicalizeSeparatedLower("\$\$")).toBe("")
            expect(interner.canonicalizeSeparatedLower("\$\$\$\$")).toBe("")
            expect(interner.canonicalizeSeparatedLower("\\\$\$\\")).toBe("")
            expect(interner.size).toBe(1)
        }

        it("respects explicit start and end ranges") {
            val interner = CanonicalKeyInterner()
            expect(interner.canonicalizeSeparatedLower("xx\\Foo\\Bar!yy", start = 2, end = 10)).toBe("foo\$\$bar")
            expect(interner.canonicalizeSeparatedLower("xxfoo\$\$baryy", start = 2, end = 10)).toBe("foo\$\$bar")
        }

        it("throws AstException on out-of-bounds range") {
            val interner = CanonicalKeyInterner()
            expect {
                interner.canonicalizeSeparatedLower("abc", start = -1, end = 2)
            }.toThrow(AstException::class)
            expect {
                interner.canonicalizeSeparatedLower("abc", start = 2, end = 1)
            }.toThrow(AstException::class)
            expect {
                interner.canonicalizeSeparatedLower("abc", start = 0, end = 4)
            }.toThrow(AstException::class)
        }
    }

    describe("canonicalizePrefixLowerLeafExact") {
        it("skips leading separators while preserving exact leaf casing") {
            val interner = CanonicalKeyInterner()
            expect(interner.canonicalizePrefixLowerLeafExact("\\Foo\\BAR")).toBe("foo\$\$BAR")
            expect(interner.canonicalizePrefixLowerLeafExact("\\\\\\Foo\\BAR")).toBe("foo\$\$BAR")
            expect(interner.canonicalizePrefixLowerLeafExact("\$\$Foo\$\$BAR")).toBe("foo\$\$BAR")
            expect(interner.canonicalizePrefixLowerLeafExact("\\\$\$foo\$\$BAR")).toBe("foo\$\$BAR")
            expect(interner.canonicalizePrefixLowerLeafExact("Foo\\BAR")).toBe("foo\$\$BAR")
            expect(interner.canonicalizePrefixLowerLeafExact("foo\$\$BAR")).toBe("foo\$\$BAR")
            expect(interner.size).toBe(1)
        }

        it("preserves exact casing for root-level constants with leading separators") {
            val interner = CanonicalKeyInterner()
            expect(interner.canonicalizePrefixLowerLeafExact("\\BAR")).toBe("BAR")
            expect(interner.canonicalizePrefixLowerLeafExact("\\\\BAR")).toBe("BAR")
            expect(interner.canonicalizePrefixLowerLeafExact("\$\$BAR")).toBe("BAR")
            expect(interner.canonicalizePrefixLowerLeafExact("BAR")).toBe("BAR")
            expect(interner.size).toBe(1)
        }

        it("returns empty string for empty and all-separator inputs") {
            val interner = CanonicalKeyInterner()
            expect(interner.canonicalizePrefixLowerLeafExact("")).toBe("")
            expect(interner.canonicalizePrefixLowerLeafExact("\\")).toBe("")
            expect(interner.canonicalizePrefixLowerLeafExact("\\\\\\")).toBe("")
            expect(interner.canonicalizePrefixLowerLeafExact("\$\$")).toBe("")
            expect(interner.canonicalizePrefixLowerLeafExact("\\\$\$\\")).toBe("")
            expect(interner.size).toBe(1)
        }

        it("handles empty toSep by skipping only leading fromSep") {
            val interner = CanonicalKeyInterner()
            expect(interner.canonicalizePrefixLowerLeafExact("\\Foo\\BAR", toSep = "")).toBe("fooBAR")
        }

        it("throws AstException on out-of-bounds range") {
            val interner = CanonicalKeyInterner()
            expect {
                interner.canonicalizePrefixLowerLeafExact("abc", start = -1, end = 2)
            }.toThrow(AstException::class)
            expect {
                interner.canonicalizePrefixLowerLeafExact("abc", start = 2, end = 1)
            }.toThrow(AstException::class)
            expect {
                interner.canonicalizePrefixLowerLeafExact("abc", start = 0, end = 4)
            }.toThrow(AstException::class)
        }
    }
}
