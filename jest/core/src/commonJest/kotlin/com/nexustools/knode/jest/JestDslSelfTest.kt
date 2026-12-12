package com.nexustools.knode.jest

import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.JestSuiteRegistry
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.runner.JestRunConfig
import com.nexustools.knode.jest.runner.JestRunnerEngine
import com.nexustools.knode.jest.runner.JestTestStatus
import kotlinx.coroutines.delay

@JestSuite
val jestDslSelfTestSuite: JestSuiteNode = jestSuite("JestDslSelfTest") {
    describe("lifecycle hook execution order") {
        val events = mutableListOf<String>()

        beforeAll { events.add("outer:beforeAll") }
        afterAll { events.add("outer:afterAll") }
        beforeEach { events.add("outer:beforeEach") }
        afterEach { events.add("outer:afterEach") }

        it("runs outer hooks before inner describe hooks") {
            events.add("outer:test")
            expect(events).toEqual(
                listOf("outer:beforeAll", "outer:beforeEach", "outer:test")
            )
        }

        describe("inner suite") {
            beforeAll { events.add("inner:beforeAll") }
            afterAll { events.add("inner:afterAll") }
            beforeEach { events.add("inner:beforeEach") }
            afterEach { events.add("inner:afterEach") }

            it("nests outer and inner hooks deterministically") {
                events.add("inner:test")
                expect(events).toEqual(
                    listOf(
                        "outer:beforeAll",
                        "outer:beforeEach",
                        "outer:test",
                        "outer:afterEach",
                        "inner:beforeAll",
                        "outer:beforeEach",
                        "inner:beforeEach",
                        "inner:test"
                    )
                )
            }
        }
    }

    describe("parameterized describe.each and it.each") {
        val cases = listOf(
            mapOf("a" to 2, "b" to 3, "sum" to 5),
            mapOf("a" to 10, "b" to 20, "sum" to 30)
        )

        it.each(cases)("row %# adds \$a + \$b = \$sum") { row ->
            val a = row["a"] as Int
            val b = row["b"] as Int
            val sum = row["sum"] as Int
            expect(a + b).toBe(sum)
        }

        it.each(
            listOf(
                Triple("hi", 7, 2.5),
                Triple("ok", 9, 1.25)
            )
        )("formats printf %s %d %i %f %j %o row=%#") { (text, num, dbl) ->
            expect(text.length).toBe(2)
            expect(num).toBeGreaterThan(0)
            expect(dbl).toBeGreaterThan(1.0)
        }

        describe.each(listOf(1 to 2, 3 to 6))("suite %d -> %d") { (input, expected) ->
            it("doubles input") {
                expect(input * 2).toBe(expected)
            }
        }
    }

    describe("modifiers, failing, todo, skip, only, and assertions(n)") {
        it("validates expect.assertions and context metadata") {
            assertions(3)
            hasAssertions()
            expect(testName).toBe("validates expect.assertions and context metadata")
            expect(currentRetry).toBe(0)
            expect(signal).toBeNotNull()
        }

        it.failing("expects failure and passes when assertion fails") {
            expect(1).toBe(2)
        }

        it.concurrent("supports concurrent async test 1") {
            delay(5)
            expect(true).toBeTruthy()
        }

        it.concurrent("supports concurrent async test 2") {
            delay(5)
            expect("knode").toContain("node")
        }

        it("honors .only, .skip, .todo, and .failing in isolated runner") {
            val isolated = jestSuite("isolated-modifiers") {
                it("skipped by only") {
                    expect(1).toBe(999)
                }
                it.only("runs because of only") {
                    expect(2 + 2).toBe(4)
                }
                it.skip("explicitly skipped") {
                    expect(1).toBe(2)
                }
                it.todo("pending implementation")
            }
            JestSuiteRegistry.remove(isolated)
            val report = JestRunnerEngine(
                config = JestRunConfig(colors = false),
                reporters = emptyList()
            ).run(listOf(isolated))

            expect(report.totalCount).toBe(4)
            expect(report.passedCount).toBe(1)
            expect(report.skippedCount).toBe(2)
            expect(report.todoCount).toBe(1)
            expect(report.failedCount).toBe(0)
            expect(report.outcomes.first { it.testName == "pending implementation" }.status)
                .toBe(JestTestStatus.TODO)
        }
    }
}
