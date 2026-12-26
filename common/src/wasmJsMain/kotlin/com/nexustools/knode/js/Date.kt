@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsException

@JsFun("() => new globalThis.Date()")
private external fun wDateNowObj(): JsAny

@JsFun("(ms) => new globalThis.Date(ms)")
private external fun wDateFromMs(ms: Double): JsAny

@JsFun("(s) => new globalThis.Date(s)")
private external fun wDateFromStr(s: String): JsAny

@JsFun("(y, m, d, h, min, s, ms) => new globalThis.Date(y, m, d, h, min, s, ms)")
private external fun wDateFromParts(y: Int, m: Int, d: Int, h: Int, min: Int, s: Int, ms: Int): JsAny

@JsFun("() => globalThis.Date.now()")
private external fun wDateNow(): Double

@JsFun("(s) => globalThis.Date.parse(s)")
private external fun wDateParse(s: String): Double

@JsFun("(y, m, d, h, min, s, ms) => globalThis.Date.UTC(y, m, d, h, min, s, ms)")
private external fun wDateUtc(y: Int, m: Int, d: Int, h: Int, min: Int, s: Int, ms: Int): Double

@JsFun("(d) => d.getTime()")
private external fun wDateGetTime(d: JsAny): Double

@JsFun("(d) => d.getTimezoneOffset() | 0")
private external fun wDateGetTimezoneOffset(d: JsAny): Int

@JsFun("(d) => d.getFullYear() | 0")
private external fun wDateGetFullYear(d: JsAny): Int

@JsFun("(d) => d.getMonth() | 0")
private external fun wDateGetMonth(d: JsAny): Int

@JsFun("(d) => d.getDate() | 0")
private external fun wDateGetDate(d: JsAny): Int

@JsFun("(d) => d.getDay() | 0")
private external fun wDateGetDay(d: JsAny): Int

@JsFun("(d) => d.getHours() | 0")
private external fun wDateGetHours(d: JsAny): Int

@JsFun("(d) => d.getMinutes() | 0")
private external fun wDateGetMinutes(d: JsAny): Int

@JsFun("(d) => d.getSeconds() | 0")
private external fun wDateGetSeconds(d: JsAny): Int

@JsFun("(d) => d.getMilliseconds() | 0")
private external fun wDateGetMilliseconds(d: JsAny): Int

@JsFun("(d) => d.getUTCFullYear() | 0")
private external fun wDateGetUTCFullYear(d: JsAny): Int

@JsFun("(d) => d.getUTCMonth() | 0")
private external fun wDateGetUTCMonth(d: JsAny): Int

@JsFun("(d) => d.getUTCDate() | 0")
private external fun wDateGetUTCDate(d: JsAny): Int

@JsFun("(d) => d.getUTCDay() | 0")
private external fun wDateGetUTCDay(d: JsAny): Int

@JsFun("(d) => d.getUTCHours() | 0")
private external fun wDateGetUTCHours(d: JsAny): Int

@JsFun("(d) => d.getUTCMinutes() | 0")
private external fun wDateGetUTCMinutes(d: JsAny): Int

@JsFun("(d) => d.getUTCSeconds() | 0")
private external fun wDateGetUTCSeconds(d: JsAny): Int

@JsFun("(d) => d.getUTCMilliseconds() | 0")
private external fun wDateGetUTCMilliseconds(d: JsAny): Int

@JsFun("(d, t) => d.setTime(t)")
private external fun wDateSetTime(d: JsAny, t: Double): Double

@JsFun("(d, y, m, day) => d.setFullYear(y, m, day)")
private external fun wDateSetFullYear(d: JsAny, y: Int, m: Int, day: Int): Double

@JsFun("(d, m, day) => d.setMonth(m, day)")
private external fun wDateSetMonth(d: JsAny, m: Int, day: Int): Double

@JsFun("(d, day) => d.setDate(day)")
private external fun wDateSetDate(d: JsAny, day: Int): Double

@JsFun("(d, h, m, s, ms) => d.setHours(h, m, s, ms)")
private external fun wDateSetHours(d: JsAny, h: Int, m: Int, s: Int, ms: Int): Double

@JsFun("(d, m, s, ms) => d.setMinutes(m, s, ms)")
private external fun wDateSetMinutes(d: JsAny, m: Int, s: Int, ms: Int): Double

@JsFun("(d, s, ms) => d.setSeconds(s, ms)")
private external fun wDateSetSeconds(d: JsAny, s: Int, ms: Int): Double

@JsFun("(d, ms) => d.setMilliseconds(ms)")
private external fun wDateSetMilliseconds(d: JsAny, ms: Int): Double

@JsFun("(d, y, m, day) => d.setUTCFullYear(y, m, day)")
private external fun wDateSetUTCFullYear(d: JsAny, y: Int, m: Int, day: Int): Double

@JsFun("(d, m, day) => d.setUTCMonth(m, day)")
private external fun wDateSetUTCMonth(d: JsAny, m: Int, day: Int): Double

@JsFun("(d, day) => d.setUTCDate(day)")
private external fun wDateSetUTCDate(d: JsAny, day: Int): Double

@JsFun("(d, h, m, s, ms) => d.setUTCHours(h, m, s, ms)")
private external fun wDateSetUTCHours(d: JsAny, h: Int, m: Int, s: Int, ms: Int): Double

@JsFun("(d, m, s, ms) => d.setUTCMinutes(m, s, ms)")
private external fun wDateSetUTCMinutes(d: JsAny, m: Int, s: Int, ms: Int): Double

@JsFun("(d, s, ms) => d.setUTCSeconds(s, ms)")
private external fun wDateSetUTCSeconds(d: JsAny, s: Int, ms: Int): Double

@JsFun("(d, ms) => d.setUTCMilliseconds(ms)")
private external fun wDateSetUTCMilliseconds(d: JsAny, ms: Int): Double

@JsFun("(d) => d.toISOString()")
private external fun wDateToIso(d: JsAny): String

@JsFun("(d) => d.toUTCString()")
private external fun wDateToUtc(d: JsAny): String

@JsFun("(d) => d.toJSON()")
private external fun wDateToJson(d: JsAny): String?

@JsFun("(d) => d.toDateString()")
private external fun wDateToDateString(d: JsAny): String

@JsFun("(d) => d.toTimeString()")
private external fun wDateToTimeString(d: JsAny): String

@JsFun("(d) => d.toString()")
private external fun wDateToString(d: JsAny): String

actual class Date private constructor(
    internal val raw: JsAny
) {
    actual constructor() : this(wDateNowObj())
    actual constructor(epochMillis: Double) : this(wDateFromMs(epochMillis))
    actual constructor(dateString: String) : this(wDateFromStr(dateString))
    actual constructor(
        year: Int,
        month: Int,
        day: Int,
        hours: Int,
        minutes: Int,
        seconds: Int,
        milliseconds: Int
    ) : this(wDateFromParts(year, month, day, hours, minutes, seconds, milliseconds))

    actual fun getTime(): Double = wDateGetTime(raw)
    actual fun valueOf(): Double = wDateGetTime(raw)
    actual fun getTimezoneOffset(): Int = wDateGetTimezoneOffset(raw)

    actual fun getFullYear(): Int = wDateGetFullYear(raw)
    actual fun getMonth(): Int = wDateGetMonth(raw)
    actual fun getDate(): Int = wDateGetDate(raw)
    actual fun getDay(): Int = wDateGetDay(raw)
    actual fun getHours(): Int = wDateGetHours(raw)
    actual fun getMinutes(): Int = wDateGetMinutes(raw)
    actual fun getSeconds(): Int = wDateGetSeconds(raw)
    actual fun getMilliseconds(): Int = wDateGetMilliseconds(raw)

    actual fun getUTCFullYear(): Int = wDateGetUTCFullYear(raw)
    actual fun getUTCMonth(): Int = wDateGetUTCMonth(raw)
    actual fun getUTCDate(): Int = wDateGetUTCDate(raw)
    actual fun getUTCDay(): Int = wDateGetUTCDay(raw)
    actual fun getUTCHours(): Int = wDateGetUTCHours(raw)
    actual fun getUTCMinutes(): Int = wDateGetUTCMinutes(raw)
    actual fun getUTCSeconds(): Int = wDateGetUTCSeconds(raw)
    actual fun getUTCMilliseconds(): Int = wDateGetUTCMilliseconds(raw)

    actual fun setTime(time: Double): Double = wDateSetTime(raw, time)
    actual fun setFullYear(year: Int, month: Int, day: Int): Double = wDateSetFullYear(raw, year, month, day)
    actual fun setMonth(month: Int, day: Int): Double = wDateSetMonth(raw, month, day)
    actual fun setDate(day: Int): Double = wDateSetDate(raw, day)
    actual fun setHours(hours: Int, minutes: Int, seconds: Int, milliseconds: Int): Double =
        wDateSetHours(raw, hours, minutes, seconds, milliseconds)

    actual fun setMinutes(minutes: Int, seconds: Int, milliseconds: Int): Double =
        wDateSetMinutes(raw, minutes, seconds, milliseconds)

    actual fun setSeconds(seconds: Int, milliseconds: Int): Double = wDateSetSeconds(raw, seconds, milliseconds)
    actual fun setMilliseconds(milliseconds: Int): Double = wDateSetMilliseconds(raw, milliseconds)

    actual fun setUTCFullYear(year: Int, month: Int, day: Int): Double = wDateSetUTCFullYear(raw, year, month, day)
    actual fun setUTCMonth(month: Int, day: Int): Double = wDateSetUTCMonth(raw, month, day)
    actual fun setUTCDate(day: Int): Double = wDateSetUTCDate(raw, day)
    actual fun setUTCHours(hours: Int, minutes: Int, seconds: Int, milliseconds: Int): Double =
        wDateSetUTCHours(raw, hours, minutes, seconds, milliseconds)

    actual fun setUTCMinutes(minutes: Int, seconds: Int, milliseconds: Int): Double =
        wDateSetUTCMinutes(raw, minutes, seconds, milliseconds)

    actual fun setUTCSeconds(seconds: Int, milliseconds: Int): Double = wDateSetUTCSeconds(raw, seconds, milliseconds)
    actual fun setUTCMilliseconds(milliseconds: Int): Double = wDateSetUTCMilliseconds(raw, milliseconds)

    actual fun toISOString(): String = try {
        wDateToIso(raw)
    } catch (ex: JsException) {
        throw KNodeJsInterop.mapJsException(ex, "ERR_RANGE_ERROR")
    }

    actual fun toUTCString(): String = wDateToUtc(raw)
    actual fun toJSON(): String? = wDateToJson(raw)
    actual fun toDateString(): String = wDateToDateString(raw)
    actual fun toTimeString(): String = wDateToTimeString(raw)
    actual override fun toString(): String = wDateToString(raw)

    actual companion object {
        internal fun wrapRaw(raw: JsAny): Date = Date(raw)

        actual fun now(): Double = wDateNow()
        actual fun parse(dateString: String): Double = wDateParse(dateString)
        actual fun UTC(
            year: Int,
            month: Int,
            day: Int,
            hours: Int,
            minutes: Int,
            seconds: Int,
            milliseconds: Int
        ): Double = wDateUtc(year, month, day, hours, minutes, seconds, milliseconds)
    }
}
