package com.nexustools.knode.modules.fs

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("SystemFsOpenFlags")
val systemFsOpenFlagsSuite = jestSuite("SystemFsOpenFlags") {
    describe("SystemFsOpenFlags") {
        it("openFlagsParsesAllModesAndRejectsInvalidFlag") {
            val cases = listOf(
                "r" to listOf(true, false, false, false, false, false),
                "rs" to listOf(true, false, false, false, false, false),
                "sr" to listOf(true, false, false, false, false, false),
                "r+" to listOf(true, true, false, false, false, false),
                "rs+" to listOf(true, true, false, false, false, false),
                "sr+" to listOf(true, true, false, false, false, false),
                "w" to listOf(false, true, true, false, true, false),
                "wx" to listOf(false, true, true, true, true, false),
                "xw" to listOf(false, true, true, true, true, false),
                "w+" to listOf(true, true, true, false, true, false),
                "wx+" to listOf(true, true, true, true, true, false),
                "xw+" to listOf(true, true, true, true, true, false),
                "a" to listOf(false, true, true, false, false, true),
                "ax" to listOf(false, true, true, true, false, true),
                "xa" to listOf(false, true, true, true, false, true),
                "a+" to listOf(true, true, true, false, false, true),
                "ax+" to listOf(true, true, true, true, false, true),
                "xa+" to listOf(true, true, true, true, false, true)
            )
            for ((flag, expected) in cases) {
                val parsed = FsOpenFlags.parse(flag)
                expect(listOf(parsed.read, parsed.write, parsed.create, parsed.exclusive, parsed.truncate, parsed.append))
                    .toEqual(expected)
            }
            var invalidCode: String? = null
            try {
                FsOpenFlags.parse("rw")
            } catch (err: KNodeException) {
                invalidCode = err.code
            }
            expect(invalidCode).toBe("ERR_INVALID_ARG_VALUE")
        }
    }
}
