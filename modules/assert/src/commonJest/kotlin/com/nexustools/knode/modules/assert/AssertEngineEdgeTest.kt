package com.nexustools.knode.modules.assert

import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId

@JestSuite("AssertEngineEdge")
val assertEngineEdgeSuite = jestSuite("AssertEngineEdge") {
    describe("KNodeAssertEngine and KNodeAssert edge branches") {
        it("covers loose equality coercion, strict equality, throws/doesNotThrow, and rejects/doesNotReject overloads") {
            expect(KNodeAssertModuleProvider.moduleId).toBe(KNodeModuleId.ASSERT)
            expect(KNodeAssertModuleProvider.create()).toBe(KNodeAssert)

            val engine = KNodeAssertEngine(strictMode = false)
            val strictEngine = KNodeAssertEngine(strictMode = true)

            // Loose equality across NaN, Byte/Short/Int/Long, String/Number, Boolean/Number
            engine.equal(1.toByte(), 1.toShort())
            engine.equal(10L, 10L)
            engine.equal(" 42 ", 42)
            engine.equal(0, false)
            engine.equal(false, 0)
            engine.notEqual(null, 0)
            engine.notEqual(1, null)
            engine.notEqual(Float.NaN, 1.0f)
            engine.notEqual(1.0, Double.NaN)
            engine.notEqual(1, "not-a-number")
            engine.notEqual("not-a-number", 1)
            engine.notEqual("a", "b")

            // Strict equality edge branches
            strictEngine.notStrictEqual(null, 1)
            strictEngine.notStrictEqual(1, null)
            strictEngine.strictEqual(Double.NaN, Double.NaN)
            strictEngine.strictEqual(Float.NaN, Float.NaN)
            strictEngine.notStrictEqual(1, 1L)
            strictEngine.notStrictEqual(listOf(1), listOf(1))
            expect { strictEngine.strictEqual(1, "1") }.toThrow(KNodeAssertionError::class)

            // throws & doesNotThrow overloads (type, regex, validator)
            expect {
                engine.throws({ throw IllegalStateException("abc") }, IllegalArgumentException::class)
            }.toThrow(KNodeAssertionError::class)
            expect {
                engine.throws({ throw IllegalStateException("abc") }, Regex("xyz"))
            }.toThrow(KNodeAssertionError::class)
            expect {
                engine.throws({ throw IllegalStateException("abc") }, { false })
            }.toThrow(KNodeAssertionError::class)
            expect {
                engine.doesNotThrow({ throw IllegalStateException("keep") }, IllegalArgumentException::class)
            }.toThrow(IllegalStateException::class)
            var propagated = false
            try {
                engine.doesNotThrow({ throw IllegalArgumentException("pass-through") }, IllegalStateException::class)
            } catch (_: IllegalArgumentException) {
                propagated = true
            }
            expect(propagated).toBe(true)
            expect {
                engine.doesNotThrow({ throw IllegalStateException("blocked") }, IllegalStateException::class)
            }.toThrow(KNodeAssertionError::class)

            // rejects & doesNotReject block/type/regex overloads
            val syncThrowReject = engine.rejects({ throw IllegalStateException("sync-err") })
            expect(syncThrowReject.await()).toBeInstanceOf(IllegalStateException::class)
            expect.suspending {
                engine.rejects(KNodePromise.reject<Unit>(IllegalStateException("wrong-type")), IllegalArgumentException::class).await()
            }.rejects.toThrow()
            expect.suspending {
                engine.rejects(KNodePromise.reject<Unit>(IllegalStateException("mismatch")), Regex("zzz")).await()
            }.rejects.toThrow()
            expect.suspending {
                engine.doesNotReject({ throw IllegalStateException("sync-reject") }).await()
            }.rejects.toThrow()
            engine.doesNotReject({ KNodePromise.resolve("ok") }).await()

            // Strict mode delegations, deepEqual/deepStrictEqual, match/doesNotMatch, ifError, fail, invoke
            strictEngine(true, "truthy")
            expect { strictEngine.ok(0.0f) }.toThrow(KNodeAssertionError::class)
            expect { strictEngine.ok(0.toByte()) }.toThrow(KNodeAssertionError::class)
            expect { strictEngine.equal(1, "1") }.toThrow(KNodeAssertionError::class)
            strictEngine.notEqual(1, "1")
            strictEngine.deepEqual(listOf(1, 2), listOf(1, 2))
            expect { strictEngine.deepEqual(listOf(1), listOf("1")) }.toThrow(KNodeAssertionError::class)
            strictEngine.notDeepEqual(listOf(1), listOf("1"))
            expect { strictEngine.notDeepEqual(listOf(1), listOf(1)) }.toThrow(KNodeAssertionError::class)
            expect { engine.deepStrictEqual(listOf(1), listOf(2)) }.toThrow(KNodeAssertionError::class)
            expect { engine.notDeepStrictEqual(listOf(1), listOf(1)) }.toThrow(KNodeAssertionError::class)

            engine.match("abc123", Regex("\\d+"))
            expect { engine.match("abc", Regex("\\d+")) }.toThrow(KNodeAssertionError::class)
            engine.doesNotMatch("abc", Regex("\\d+"))
            expect { engine.doesNotMatch("abc1", Regex("\\d+")) }.toThrow(KNodeAssertionError::class)

            engine.ifError(null)
            expect { engine.ifError(IllegalStateException("err-val")) }.toThrow(KNodeAssertionError::class)
            expect { engine.ifError("unexpected") }.toThrow(KNodeAssertionError::class)
            expect { engine.fail("custom fail") }.toThrow(KNodeAssertionError::class)
            expect { engine.fail(1, 2, null, "===") }.toThrow(KNodeAssertionError::class)

            expect(engine.throws({ throw IllegalStateException("match-ok") }, Regex("match-ok"))).toBeInstanceOf(IllegalStateException::class)
            expect(engine.throws({ throw IllegalStateException("val-ok") }, { it.message == "val-ok" })).toBeInstanceOf(IllegalStateException::class)
            expect(engine.rejects(KNodePromise.reject<Unit>(IllegalStateException("rx-ok")), Regex("rx-ok")).await())
                .toBeInstanceOf(IllegalStateException::class)
            expect(engine.rejects(KNodePromise.reject<Unit>(IllegalArgumentException("k-ok")), IllegalArgumentException::class).await())
                .toBeInstanceOf(IllegalArgumentException::class)
        }
    }
}
