package com.nexustools.knode.js

/**
 * ECMA-262 `Date` built-in class.
 */
expect class Date {
    constructor()
    constructor(epochMillis: Double)
    constructor(dateString: String)
    constructor(
        year: Int,
        month: Int,
        day: Int = 1,
        hours: Int = 0,
        minutes: Int = 0,
        seconds: Int = 0,
        milliseconds: Int = 0
    )

    fun getTime(): Double
    fun valueOf(): Double
    fun getTimezoneOffset(): Int

    fun getFullYear(): Int
    fun getMonth(): Int
    fun getDate(): Int
    fun getDay(): Int
    fun getHours(): Int
    fun getMinutes(): Int
    fun getSeconds(): Int
    fun getMilliseconds(): Int

    fun getUTCFullYear(): Int
    fun getUTCMonth(): Int
    fun getUTCDate(): Int
    fun getUTCDay(): Int
    fun getUTCHours(): Int
    fun getUTCMinutes(): Int
    fun getUTCSeconds(): Int
    fun getUTCMilliseconds(): Int

    fun setTime(time: Double): Double
    fun setFullYear(year: Int, month: Int = getMonth(), day: Int = getDate()): Double
    fun setMonth(month: Int, day: Int = getDate()): Double
    fun setDate(day: Int): Double
    fun setHours(
        hours: Int,
        minutes: Int = getMinutes(),
        seconds: Int = getSeconds(),
        milliseconds: Int = getMilliseconds()
    ): Double
    fun setMinutes(
        minutes: Int,
        seconds: Int = getSeconds(),
        milliseconds: Int = getMilliseconds()
    ): Double
    fun setSeconds(seconds: Int, milliseconds: Int = getMilliseconds()): Double
    fun setMilliseconds(milliseconds: Int): Double

    fun setUTCFullYear(year: Int, month: Int = getUTCMonth(), day: Int = getUTCDate()): Double
    fun setUTCMonth(month: Int, day: Int = getUTCDate()): Double
    fun setUTCDate(day: Int): Double
    fun setUTCHours(
        hours: Int,
        minutes: Int = getUTCMinutes(),
        seconds: Int = getUTCSeconds(),
        milliseconds: Int = getUTCMilliseconds()
    ): Double
    fun setUTCMinutes(
        minutes: Int,
        seconds: Int = getUTCSeconds(),
        milliseconds: Int = getUTCMilliseconds()
    ): Double
    fun setUTCSeconds(seconds: Int, milliseconds: Int = getUTCMilliseconds()): Double
    fun setUTCMilliseconds(milliseconds: Int): Double

    fun toISOString(): String
    fun toUTCString(): String
    fun toJSON(): String?
    fun toDateString(): String
    fun toTimeString(): String
    override fun toString(): String

    companion object {
        fun now(): Double
        fun parse(dateString: String): Double
        fun UTC(
            year: Int,
            month: Int,
            day: Int = 1,
            hours: Int = 0,
            minutes: Int = 0,
            seconds: Int = 0,
            milliseconds: Int = 0
        ): Double
    }
}
