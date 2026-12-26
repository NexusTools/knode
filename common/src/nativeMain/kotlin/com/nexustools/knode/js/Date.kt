@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.nexustools.knode.js

import kotlin.time.Clock

actual class Date private constructor(
    private val state: SystemDateState
) {
    actual constructor() : this(
        SystemDateState(now(), ::nativeLocalTimezoneOffsetMillis)
    )

    actual constructor(epochMillis: Double) : this(
        SystemDateState(epochMillis, ::nativeLocalTimezoneOffsetMillis)
    )

    actual constructor(dateString: String) : this(
        SystemDateState(parse(dateString), ::nativeLocalTimezoneOffsetMillis)
    )

    actual constructor(
        year: Int,
        month: Int,
        day: Int,
        hours: Int,
        minutes: Int,
        seconds: Int,
        milliseconds: Int
    ) : this(
        SystemDateState(
            EcmaDateMath.makeDate(year, month, day, hours, minutes, seconds, milliseconds).let { utcMs ->
                if (utcMs.isNaN()) Double.NaN
                else EcmaDateMath.localToUtcEpochMs(utcMs.toLong(), ::nativeLocalTimezoneOffsetMillis)
            },
            ::nativeLocalTimezoneOffsetMillis
        )
    )

    actual fun getTime(): Double = state.getTime()
    actual fun valueOf(): Double = state.getTime()
    actual fun getTimezoneOffset(): Int = state.getTimezoneOffset()

    actual fun getFullYear(): Int = state.getFullYear()
    actual fun getMonth(): Int = state.getMonth()
    actual fun getDate(): Int = state.getDate()
    actual fun getDay(): Int = state.getDay()
    actual fun getHours(): Int = state.getHours()
    actual fun getMinutes(): Int = state.getMinutes()
    actual fun getSeconds(): Int = state.getSeconds()
    actual fun getMilliseconds(): Int = state.getMilliseconds()

    actual fun getUTCFullYear(): Int = state.getUTCFullYear()
    actual fun getUTCMonth(): Int = state.getUTCMonth()
    actual fun getUTCDate(): Int = state.getUTCDate()
    actual fun getUTCDay(): Int = state.getUTCDay()
    actual fun getUTCHours(): Int = state.getUTCHours()
    actual fun getUTCMinutes(): Int = state.getUTCMinutes()
    actual fun getUTCSeconds(): Int = state.getUTCSeconds()
    actual fun getUTCMilliseconds(): Int = state.getUTCMilliseconds()

    actual fun setTime(time: Double): Double = state.setTime(time)
    actual fun setFullYear(year: Int, month: Int, day: Int): Double = state.setFullYear(year, month, day)
    actual fun setMonth(month: Int, day: Int): Double = state.setMonth(month, day)
    actual fun setDate(day: Int): Double = state.setDate(day)
    actual fun setHours(hours: Int, minutes: Int, seconds: Int, milliseconds: Int): Double =
        state.setHours(hours, minutes, seconds, milliseconds)

    actual fun setMinutes(minutes: Int, seconds: Int, milliseconds: Int): Double =
        state.setMinutes(minutes, seconds, milliseconds)

    actual fun setSeconds(seconds: Int, milliseconds: Int): Double = state.setSeconds(seconds, milliseconds)
    actual fun setMilliseconds(milliseconds: Int): Double = state.setMilliseconds(milliseconds)

    actual fun setUTCFullYear(year: Int, month: Int, day: Int): Double = state.setUTCFullYear(year, month, day)
    actual fun setUTCMonth(month: Int, day: Int): Double = state.setUTCMonth(month, day)
    actual fun setUTCDate(day: Int): Double = state.setUTCDate(day)
    actual fun setUTCHours(hours: Int, minutes: Int, seconds: Int, milliseconds: Int): Double =
        state.setUTCHours(hours, minutes, seconds, milliseconds)

    actual fun setUTCMinutes(minutes: Int, seconds: Int, milliseconds: Int): Double =
        state.setUTCMinutes(minutes, seconds, milliseconds)

    actual fun setUTCSeconds(seconds: Int, milliseconds: Int): Double = state.setUTCSeconds(seconds, milliseconds)
    actual fun setUTCMilliseconds(milliseconds: Int): Double = state.setUTCMilliseconds(milliseconds)

    actual fun toISOString(): String = state.toISOString()
    actual fun toUTCString(): String = state.toUTCString()
    actual fun toJSON(): String? = state.toJSON()
    actual fun toDateString(): String = state.toDateString()
    actual fun toTimeString(): String = state.toTimeString()
    actual override fun toString(): String = state.toString()

    actual companion object {
        actual fun now(): Double = Clock.System.now().toEpochMilliseconds().toDouble()

        actual fun parse(dateString: String): Double =
            EcmaDateMath.parse(dateString, ::nativeLocalTimezoneOffsetMillis)

        actual fun UTC(
            year: Int,
            month: Int,
            day: Int,
            hours: Int,
            minutes: Int,
            seconds: Int,
            milliseconds: Int
        ): Double = EcmaDateMath.makeDate(year, month, day, hours, minutes, seconds, milliseconds)
    }
}
