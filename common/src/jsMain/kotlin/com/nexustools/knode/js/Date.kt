package com.nexustools.knode.js

@JsName("Date")
actual external class Date {
    actual constructor()
    actual constructor(epochMillis: Double)
    actual constructor(dateString: String)
    actual constructor(
        year: Int,
        month: Int,
        day: Int,
        hours: Int,
        minutes: Int,
        seconds: Int,
        milliseconds: Int
    )

    actual fun getTime(): Double
    actual fun valueOf(): Double
    actual fun getTimezoneOffset(): Int

    actual fun getFullYear(): Int
    actual fun getMonth(): Int
    actual fun getDate(): Int
    actual fun getDay(): Int
    actual fun getHours(): Int
    actual fun getMinutes(): Int
    actual fun getSeconds(): Int
    actual fun getMilliseconds(): Int

    actual fun getUTCFullYear(): Int
    actual fun getUTCMonth(): Int
    actual fun getUTCDate(): Int
    actual fun getUTCDay(): Int
    actual fun getUTCHours(): Int
    actual fun getUTCMinutes(): Int
    actual fun getUTCSeconds(): Int
    actual fun getUTCMilliseconds(): Int

    actual fun setTime(time: Double): Double
    actual fun setFullYear(year: Int, month: Int, day: Int): Double
    actual fun setMonth(month: Int, day: Int): Double
    actual fun setDate(day: Int): Double
    actual fun setHours(hours: Int, minutes: Int, seconds: Int, milliseconds: Int): Double
    actual fun setMinutes(minutes: Int, seconds: Int, milliseconds: Int): Double
    actual fun setSeconds(seconds: Int, milliseconds: Int): Double
    actual fun setMilliseconds(milliseconds: Int): Double

    actual fun setUTCFullYear(year: Int, month: Int, day: Int): Double
    actual fun setUTCMonth(month: Int, day: Int): Double
    actual fun setUTCDate(day: Int): Double
    actual fun setUTCHours(hours: Int, minutes: Int, seconds: Int, milliseconds: Int): Double
    actual fun setUTCMinutes(minutes: Int, seconds: Int, milliseconds: Int): Double
    actual fun setUTCSeconds(seconds: Int, milliseconds: Int): Double
    actual fun setUTCMilliseconds(milliseconds: Int): Double

    actual fun toISOString(): String
    actual fun toUTCString(): String
    actual fun toJSON(): String?
    actual fun toDateString(): String
    actual fun toTimeString(): String
    actual override fun toString(): String

    actual companion object {
        actual fun now(): Double
        actual fun parse(dateString: String): Double
        actual fun UTC(
            year: Int,
            month: Int,
            day: Int,
            hours: Int,
            minutes: Int,
            seconds: Int,
            milliseconds: Int
        ): Double
    }
}
