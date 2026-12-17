package com.nexustools.knode.jest

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.JestSuiteRegistry
import com.nexustools.knode.jest.dsl.afterAll as rootAfterAll
import com.nexustools.knode.jest.dsl.afterEach as rootAfterEach
import com.nexustools.knode.jest.dsl.beforeAll as rootBeforeAll
import com.nexustools.knode.jest.dsl.beforeEach as rootBeforeEach
import com.nexustools.knode.jest.dsl.describe as rootDescribe
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.fdescribe
import com.nexustools.knode.jest.dsl.fit
import com.nexustools.knode.jest.dsl.ftest
import com.nexustools.knode.jest.dsl.jest as rootJest
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.dsl.test as rootTest
import com.nexustools.knode.jest.dsl.xdescribe
import com.nexustools.knode.jest.dsl.xit
import com.nexustools.knode.jest.dsl.xtest
import com.nexustools.knode.jest.expect.UnsetMatcherValue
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

        it("supports describe.only, describe.skip, describe.each(vararg), top-level describe, and UnsetMatcherValue") {
            expect(UnsetMatcherValue.toString()).toBe("undefined")

            val nestedSuite = jestSuite("describe-modifiers") {
                describe.only("focused-group") {
                    it("runs") {
                        expect(10).toBe(10)
                    }
                }
                describe.skip("skipped-group") {
                    it("does not run") {
                        expect(1).toBe(2)
                    }
                }
                describe.each("alpha", "beta")("vararg %s") { label ->
                    it("handles $label") {
                        expect(label.length).toBeGreaterThan(3)
                    }
                }
            }
            JestSuiteRegistry.remove(nestedSuite)
            val nestedReport = JestRunnerEngine(
                config = JestRunConfig(colors = false),
                reporters = emptyList()
            ).run(listOf(nestedSuite))
            expect(nestedReport.passedCount).toBe(1)
            expect(nestedReport.skippedCount).toBe(3)

            // Top-level DescribeHandle (parent == null) registration and immediate cleanup
            val topNode = rootDescribe("top-level-describe") {
                it("top-test") {
                    expect("ok").toBe("ok")
                }
            }
            val topEachNodes = rootDescribe.each(1, 2)("top-each-%d") { n ->
                it("case $n") {
                    expect(n).toBeGreaterThan(0)
                }
            }
            JestSuiteRegistry.remove(topNode)
            topEachNodes.forEach { JestSuiteRegistry.remove(it) }
            val topReport = JestRunnerEngine(
                config = JestRunConfig(colors = false),
                reporters = emptyList()
            ).run(listOf(topNode) + topEachNodes)
            expect(topReport.passedCount).toBe(3)
        }

        it("covers JestGlobals top-level x/f helpers and hook scope guards") {
            expect { rootBeforeAll { } }.toThrow(IllegalStateException::class)
            expect { rootAfterAll { } }.toThrow(IllegalStateException::class)
            expect { rootBeforeEach { } }.toThrow(IllegalStateException::class)
            expect { rootAfterEach { } }.toThrow(IllegalStateException::class)

            expect(rootTest.toString().isNotEmpty()).toBe(true)
            expect(rootJest).toBeNotNull()

            val hooksTrace = mutableListOf<String>()
            val gSuite = jestSuite("globals-focused-suite") {
                rootBeforeAll(1000L) { hooksTrace.add("bAll") }
                rootAfterAll(1000L) { hooksTrace.add("aAll") }
                rootBeforeEach(1000L) { hooksTrace.add("bEach") }
                rootAfterEach(1000L) { hooksTrace.add("aEach") }
                xit("skipped-via-xit") { hooksTrace.add("xit-body") }
                xtest("skipped-via-xtest") { hooksTrace.add("xtest-body") }
                fit("only-via-fit") {
                    hooksTrace.add("fit-body")
                    expect("fit").toBe("fit")
                }
                ftest("only-via-ftest") {
                    hooksTrace.add("ftest-body")
                    expect("ftest").toBe("ftest")
                }
            }
            JestSuiteRegistry.remove(gSuite)
            val xDesc = xdescribe("top-xdescribe") {
                it("never") { expect(1).toBe(2) }
            }
            val fDesc = fdescribe("top-fdescribe") {
                it("runs-fdesc") { expect("ok").toBe("ok") }
            }
            JestSuiteRegistry.remove(xDesc)
            JestSuiteRegistry.remove(fDesc)

            val rep = JestRunnerEngine(JestRunConfig(colors = false), reporters = emptyList())
                .run(listOf(gSuite, xDesc, fDesc))
            expect(rep.passedCount).toBe(3)
            expect(rep.skippedCount).toBe(3)
            expect(hooksTrace).toContain("bAll")
            expect(hooksTrace).toContain("aAll")
        }
    }
}
