package com.nexustools.knode.js

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

@JestSuite("KNodeJsBuiltInClasses")
val knodeJsBuiltInClassesSuite = jestSuite("KNodeJsBuiltInClasses") {
    describe("KNodeJsBuiltInClasses") {
        it("dateSupportsConstructorsGettersSettersAndFormatting") {
            val nowVal = Date.now()
            expect(nowVal).toBeGreaterThan(1_700_000_000_000.0)
            val dNow = Date()
            expect(dNow.getTime()).toBeGreaterThanOrEqual(nowVal - 1000.0)

            val utcMs = Date.UTC(2026, 11, 18, 12, 34, 56, 789)
            val d = Date(utcMs)
            expect(d.valueOf()).toBe(utcMs)
            expect(d.getUTCFullYear()).toBe(2026)
            expect(d.getUTCMonth()).toBe(11)
            expect(d.getUTCDate()).toBe(18)
            expect(d.getUTCHours()).toBe(12)
            expect(d.getUTCMinutes()).toBe(34)
            expect(d.getUTCSeconds()).toBe(56)
            expect(d.getUTCMilliseconds()).toBe(789)
            expect(d.getUTCDay()).toBe(5)
            expect(d.toISOString()).toBe("2026-12-18T12:34:56.789Z")
            expect(d.toJSON()).toBe("2026-12-18T12:34:56.789Z")
            expect(d.toUTCString()).toBe("Fri, 18 Dec 2026 12:34:56 GMT")
            expect(d.toDateString().isNotEmpty()).toBe(true)
            expect(d.toTimeString().contains("GMT")).toBe(true)
            expect(d.toString().isNotEmpty()).toBe(true)

            val parsedMs = Date.parse("2026-12-18T12:34:56.789Z")
            expect(parsedMs).toBe(utcMs)
            expect(Date("2026-12-18T12:34:56.789Z").getTime()).toBe(utcMs)
            expect(Date.fromEpochMillis(utcMs.toLong()).getTime()).toBe(utcMs)
            expect(Date.parse("not-a-date")).toBeNaN()

            val local = Date(2026, 0, 15, 8, 9, 10, 250)
            expect(local.getFullYear()).toBe(2026)
            expect(local.getMonth()).toBe(0)
            expect(local.getDate()).toBe(15)
            expect(local.getHours()).toBe(8)
            expect(local.getMinutes()).toBe(9)
            expect(local.getSeconds()).toBe(10)
            expect(local.getMilliseconds()).toBe(250)
            expect(local.getTimezoneOffset()).toBeGreaterThanOrEqual(-840)
            expect(local.getTimezoneOffset()).toBeLessThanOrEqual(840)

            local.setFullYear(2027, 2, 10)
            expect(local.getFullYear()).toBe(2027)
            expect(local.getMonth()).toBe(2)
            expect(local.getDate()).toBe(10)
            local.setUTCFullYear(2028, 4, 20)
            expect(local.getUTCFullYear()).toBe(2028)
            expect(local.getUTCMonth()).toBe(4)
            expect(local.getUTCDate()).toBe(20)
            local.setUTCHours(1, 2, 3, 4)
            expect(local.getUTCHours()).toBe(1)
            expect(local.getUTCMinutes()).toBe(2)
            expect(local.getUTCSeconds()).toBe(3)
            expect(local.getUTCMilliseconds()).toBe(4)

            val invalid = Date(Double.NaN)
            expect(invalid.getTime()).toBeNaN()
            expect(invalid.toJSON()).toBeNull()
            var isoThrew = false
            try {
                invalid.toISOString()
            } catch (ex: Throwable) {
                isoThrew = true
                if (ex is KNodeException) {
                    expect(ex is RangeError).toBe(true)
                }
            }
            expect(isoThrew).toBe(true)
        }

        it("regexpSupportsFlagsLastIndexGroupsAndSyntaxValidation") {
            val re = RegExp("(?<word>[a-z]+)-(\\d+)", "gi")
            expect(re.source).toBe("(?<word>[a-z]+)-(\\d+)")
            expect(re.flags).toBe("gi")
            expect(re.global).toBe(true)
            expect(re.ignoreCase).toBe(true)
            expect(re.multiline).toBe(false)
            expect(re.dotAll).toBe(false)
            expect(re.unicode).toBe(false)
            expect(re.sticky).toBe(false)
            expect(re.toString()).toBe("/(?<word>[a-z]+)-(\\d+)/gi")

            val input = "foo-12 bar-34"
            val m1 = re.exec(input)
            expect(m1).toBeNotNull()
            expect(m1!!.index).toBe(0)
            expect(m1.input).toBe(input)
            expect(m1.length).toBe(3)
            expect(m1.matchAt(0)).toBe("foo-12")
            expect(m1.matchAt(1)).toBe("foo")
            expect(m1.matchAt(2)).toBe("12")
            expect(m1.namedGroup("word")).toBe("foo")
            expect(re.lastIndex).toBe(6)

            val m2 = re.exec(input)
            expect(m2).toBeNotNull()
            expect(m2!!.index).toBe(7)
            expect(m2.matchAt(0)).toBe("bar-34")
            expect(m2.namedGroup("word")).toBe("bar")

            expect(re.exec(input)).toBeNull()
            expect(re.lastIndex).toBe(0)

            val stickyRe = RegExp("\\d+", "y")
            stickyRe.lastIndex = 3
            expect(stickyRe.test("abc123")).toBe(true)
            expect(stickyRe.lastIndex).toBe(6)
            stickyRe.lastIndex = 0
            expect(stickyRe.test("abc123")).toBe(false)

            val dotAllRe = RegExp("a.b", "s")
            expect(dotAllRe.test("a\nb")).toBe(true)

            expect { RegExp("[unclosed") }.toThrow(SyntaxError::class)
            expect { RegExp("a", "gg") }.toThrow(SyntaxError::class)
            expect { RegExp("a", "q") }.toThrow(SyntaxError::class)
        }

        it("jsErrorHierarchyExtendsKNodeExceptionProperly") {
            val base = JsError("base")
            val typeErr = TypeError("bad type")
            val rangeErr = RangeError("out of range")
            val syntaxErr = SyntaxError("bad syntax")
            val refErr = ReferenceError("not defined")
            val uriErr = URIError("bad uri")
            val aggErr = AggregateError(listOf(typeErr, rangeErr), "multiple")

            expect(base.name).toBe("Error")
            expect(typeErr is JsError && typeErr is KNodeException).toBe(true)
            expect(rangeErr.name).toBe("RangeError")
            expect(syntaxErr.name).toBe("SyntaxError")
            expect(refErr.name).toBe("ReferenceError")
            expect(uriErr.code).toBe("ERR_URI_MALFORMED")
            expect(aggErr.errors.size).toBe(2)
            expect(aggErr.name).toBe("AggregateError")
        }

        it("urlAndUrlSearchParamsSupportParsingMutationAndLiveSync") {
            expect(URL.canParse("https://example.com/path")).toBe(true)
            expect(URL.canParse("/rel", "https://example.com/base/page")).toBe(true)
            expect(URL.canParse("not a url")).toBe(false)

            val u = URL("../v2/items?a=1&b=two#top", "https://user:pass@example.com:443/v1/old/index")
            expect(u.protocol).toBe("https:")
            expect(u.username).toBe("user")
            expect(u.password).toBe("pass")
            expect(u.hostname).toBe("example.com")
            expect(u.port).toBe("")
            expect(u.host).toBe("example.com")
            expect(u.origin).toBe("https://example.com")
            expect(u.pathname).toBe("/v1/v2/items")
            expect(u.search).toBe("?a=1&b=two")
            expect(u.hash).toBe("#top")
            expect(u.toJSON()).toBe(u.href)

            u.searchParams.append("c", "hello world")
            expect(u.searchParams.get("c")).toBe("hello world")
            expect(u.search).toContain("c=hello+world")
            u.search = "?x=9"
            expect(u.searchParams.get("x")).toBe("9")
            expect(u.searchParams.has("a")).toBe(false)

            expect { URL("not a valid url") }.toThrow(TypeError::class)

            val sp = URLSearchParams(listOf("b" to "2", "a" to "1", "b" to "3"))
            expect(sp.size).toBe(3)
            expect(sp.get("b")).toBe("2")
            expect(sp.getAll("b")).toEqual(listOf("2", "3"))
            expect(sp.has("b", "3")).toBe(true)
            expect(sp.has("b", "9")).toBe(false)
            sp.delete("b", "2")
            expect(sp.getAll("b")).toEqual(listOf("3"))
            sp.sort()
            expect(sp.keys()).toEqual(listOf("a", "b"))
            expect(sp.toString()).toBe("a=1&b=3")

            val mapSp = URLSearchParams(mapOf("k" to "v"))
            expect(mapSp.get("k")).toBe("v")
        }

        it("textEncoderAndTextDecoderHandleUtf8StreamingAndErrors") {
            val enc = TextEncoder()
            expect(enc.encoding).toBe("utf-8")
            val buf = enc.encode("hi\uD83D\uDE80")
            expect(buf.length).toBe(6)

            val dest = KNodeBuffer.alloc(4)
            val (read, written) = enc.encodeInto("a\uD83D\uDE80", dest)
            expect(read).toBe(1)
            expect(written).toBe(1)
            expect(dest[0]).toBe('a'.code.toByte())

            val dec = TextDecoder()
            expect(dec.encoding).toBe("utf-8")
            expect(dec.decode(buf)).toBe("hi\uD83D\uDE80")

            val rawRocket = "\uD83D\uDE80".encodeToByteArray()
            val streamDec = TextDecoder()
            val p1 = streamDec.decode(rawRocket.copyOfRange(0, 2), stream = true)
            val p2 = streamDec.decode(rawRocket.copyOfRange(2, 4), stream = false)
            expect(p1 + p2).toBe("\uD83D\uDE80")

            val fatalDec = TextDecoder("utf-8", fatal = true)
            expect { fatalDec.decode(byteArrayOf(0xFF.toByte())) }.toThrow(TypeError::class)
            expect { TextDecoder("totally-bogus-encoding") }.toThrow(RangeError::class)
        }

        it("headersBlobAndFormDataWorkAcrossBinaryAndTextPayloads") {
            val headers = Headers(mapOf("Content-Type" to "application/json", "X-Tag" to "one"))
            headers.append("X-Tag", "two")
            expect(headers.get("content-type")).toBe("application/json")
            expect(headers.get("x-tag")).toBe("one, two")
            expect(headers.has("X-TAG")).toBe(true)
            headers.append("Set-Cookie", "a=1")
            headers.append("Set-Cookie", "b=2")
            expect(headers.getSetCookie()).toEqual(listOf("a=1", "b=2"))
            headers.delete("x-tag")
            expect(headers.has("x-tag")).toBe(false)

            val bin = byteArrayOf(0x00, 0x7F, 0x80.toByte(), 0xFF.toByte())
            val blob = Blob(listOf("hi:", bin), type = "application/octet-stream")
            expect(blob.size).toBe(7L)
            expect(blob.type).toBe("application/octet-stream")
            val allBytes = blob.bytes().await()
            expect(allBytes.toList()).toEqual(
                listOf('h'.code.toByte(), 'i'.code.toByte(), ':'.code.toByte(), 0x00, 0x7F, 0x80.toByte(), 0xFF.toByte())
            )
            val sliced = blob.slice(0L, 2L, "text/plain")
            expect(sliced.text().await()).toBe("hi")
            expect(sliced.arrayBuffer().await().toString()).toBe("hi")

            val fd = FormData()
            fd.append("field", "alpha")
            fd.append("field", "beta")
            fd.append("file", Blob(listOf("data"), "text/plain"), "note.txt")
            expect(fd.has("field")).toBe(true)
            expect(fd.get("field")).toEqual(FormDataEntry.TextValue("alpha"))
            expect(fd.getAll("field").size).toBe(2)
            val fileEntry = fd.get("file") as FormDataEntry.FileValue
            expect(fileEntry.filename).toBe("note.txt")
            expect(fileEntry.blob.text().await()).toBe("data")
            fd.set("field", "gamma")
            expect(fd.getAll("field")).toEqual(listOf(FormDataEntry.TextValue("gamma")))
            fd.delete("field")
            expect(fd.has("field")).toBe(false)
        }

        it("eventTargetAbortControllerAndPerformanceWorkHeadlessly") {
            val target = EventTarget()
            var count = 0
            val listener: (Event) -> Unit = { ev ->
                count++
                ev.preventDefault()
            }
            target.addEventListener("ping", listener)
            val cancelableEv = Event("ping", cancelable = true)
            val notPrevented = target.dispatchEvent(cancelableEv)
            expect(count).toBe(1)
            expect(cancelableEv.defaultPrevented).toBe(true)
            expect(notPrevented).toBe(false)
            target.removeEventListener("ping", listener)
            target.dispatchEvent(Event("ping"))
            expect(count).toBe(1)

            var onceCount = 0
            target.addEventListener("once", { onceCount++ }, once = true)
            target.dispatchEvent(Event("once"))
            target.dispatchEvent(Event("once"))
            expect(onceCount).toBe(1)

            val ac = AbortController()
            expect(ac.signal.aborted).toBe(false)
            var abortEventFired = false
            ac.signal.addEventListener("abort", { abortEventFired = true })
            ac.abort("user-cancelled")
            expect(ac.signal.aborted).toBe(true)
            expect(ac.signal.reason).toBe("user-cancelled")
            expect(abortEventFired).toBe(true)
            expect { ac.signal.throwIfAborted() }.toThrow()

            val preAborted = AbortSignal.abort("already")
            expect(preAborted.aborted).toBe(true)
            expect(preAborted.reason).toBe("already")

            val combined = AbortSignal.any(listOf(AbortController().signal, preAborted))
            expect(combined.aborted).toBe(true)

            val timedOut = AbortSignal.timeout(10L)
            val done = CompletableDeferred<Boolean>()
            timedOut.addEventListener("abort", { done.complete(true) })
            expect(withTimeout(2_000L) { done.await() }).toBe(true)
            expect(timedOut.aborted).toBe(true)

            val perf = Performance.global
            expect(perf.timeOrigin).toBeGreaterThanOrEqual(0.0)
            perf.clearMarks()
            perf.clearMeasures()
            val mStart = perf.mark("knode-start")
            expect(mStart.name).toBe("knode-start")
            val mEnd = perf.mark("knode-end")
            expect(mEnd.startTime).toBeGreaterThanOrEqual(mStart.startTime)
            val meas = perf.measure("knode-dur", "knode-start", "knode-end")
            expect(meas.duration).toBeGreaterThanOrEqual(0.0)
            expect(perf.getEntriesByName("knode-dur", "measure").size).toBeGreaterThanOrEqual(1)
            perf.clearMarks("knode-start")
            perf.clearMarks("knode-end")
            perf.clearMeasures("knode-dur")

            // Zero built-in module loading
            KNodeModuleRegistry.clear()
            for (id in KNodeModuleId.entries) {
                expect(KNode.isModuleLoaded(id)).toBe(false)
            }
        }
    }
}
