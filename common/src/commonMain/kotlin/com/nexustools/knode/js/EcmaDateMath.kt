package com.nexustools.knode.js

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.truncate

internal object EcmaDateMath {
    private const val MS_PER_SECOND = 1000L
    private const val MS_PER_MINUTE = 60_000L
    private const val MS_PER_HOUR = 3_600_000L
    private const val MS_PER_DAY = 86_400_000L
    private const val MAX_TIME_MS = 8.64e15

    private val MONTH_NAMES = arrayOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    )
    private val DAY_NAMES = arrayOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

    fun timeClip(t: Double): Double {
        if (!t.isFinite() || abs(t) > MAX_TIME_MS) return Double.NaN
        val truncated = truncate(t)
        return if (truncated == 0.0) 0.0 else truncated
    }

    fun makeDate(
        year: Int,
        month: Int,
        day: Int,
        hours: Int,
        minutes: Int,
        seconds: Int,
        milliseconds: Int
    ): Double {
        val adjYear = if (year in 0..99) year + 1900 else year
        val totalMonths = month.toLong()
        val yearOffset = floorDiv(totalMonths, 12L)
        val normalizedMonth = floorMod(totalMonths, 12L).toInt()
        val finalYear = adjYear.toLong() + yearOffset
        val days = daysFromCivil(finalYear, normalizedMonth + 1, 1) + (day.toLong() - 1L)
        val totalMs = days.toDouble() * MS_PER_DAY.toDouble() +
            hours.toDouble() * MS_PER_HOUR.toDouble() +
            minutes.toDouble() * MS_PER_MINUTE.toDouble() +
            seconds.toDouble() * MS_PER_SECOND.toDouble() +
            milliseconds.toDouble()
        return timeClip(totalMs)
    }

    fun utcToLocalEpochMs(utcMs: Long, offsetProvider: (Long) -> Int): Long =
        utcMs + offsetProvider(utcMs).toLong()

    fun localToUtcEpochMs(localMs: Long, offsetProvider: (Long) -> Int): Double {
        val guessOffset = offsetProvider(localMs).toLong()
        val utcGuess = localMs - guessOffset
        val refinedOffset = offsetProvider(utcGuess).toLong()
        return timeClip((localMs - refinedOffset).toDouble())
    }

    data class Fields(
        val year: Int,
        val month: Int,
        val day: Int,
        val weekday: Int,
        val hours: Int,
        val minutes: Int,
        val seconds: Int,
        val milliseconds: Int
    )

    fun decompose(epochMs: Long): Fields {
        val day = floorDiv(epochMs, MS_PER_DAY)
        val timeInDay = floorMod(epochMs, MS_PER_DAY)
        val (year, month1, dayOfMonth) = civilFromDays(day)
        val weekday = floorMod(day + 4L, 7L).toInt()
        val hours = (timeInDay / MS_PER_HOUR).toInt()
        val minutes = ((timeInDay % MS_PER_HOUR) / MS_PER_MINUTE).toInt()
        val seconds = ((timeInDay % MS_PER_MINUTE) / MS_PER_SECOND).toInt()
        val milliseconds = (timeInDay % MS_PER_SECOND).toInt()
        return Fields(
            year = year.toInt(),
            month = month1 - 1,
            day = dayOfMonth,
            weekday = weekday,
            hours = hours,
            minutes = minutes,
            seconds = seconds,
            milliseconds = milliseconds
        )
    }

    fun formatIso(epochMs: Double): String {
        if (epochMs.isNaN()) {
            throw RangeError("Invalid time value")
        }
        val f = decompose(epochMs.toLong())
        val yearStr = when {
            f.year in 0..9999 -> pad(f.year, 4)
            f.year < 0 -> "-" + pad(-f.year, 6)
            else -> "+" + pad(f.year, 6)
        }
        return "$yearStr-${pad(f.month + 1, 2)}-${pad(f.day, 2)}T" +
            "${pad(f.hours, 2)}:${pad(f.minutes, 2)}:${pad(f.seconds, 2)}.${pad(f.milliseconds, 3)}Z"
    }

    fun formatUtcString(epochMs: Double): String {
        if (epochMs.isNaN()) return "Invalid Date"
        val f = decompose(epochMs.toLong())
        return "${DAY_NAMES[f.weekday]}, ${pad(f.day, 2)} ${MONTH_NAMES[f.month]} ${formatSignedYear4(f.year)} " +
            "${pad(f.hours, 2)}:${pad(f.minutes, 2)}:${pad(f.seconds, 2)} GMT"
    }

    fun formatDateString(epochMs: Double, offsetProvider: (Long) -> Int): String {
        if (epochMs.isNaN()) return "Invalid Date"
        val f = decompose(utcToLocalEpochMs(epochMs.toLong(), offsetProvider))
        return "${DAY_NAMES[f.weekday]} ${MONTH_NAMES[f.month]} ${pad(f.day, 2)} ${formatSignedYear4(f.year)}"
    }

    fun formatTimeString(epochMs: Double, offsetProvider: (Long) -> Int): String {
        if (epochMs.isNaN()) return "Invalid Date"
        val utc = epochMs.toLong()
        val offsetMs = offsetProvider(utc)
        val f = decompose(utc + offsetMs.toLong())
        val totalMins = offsetMs / 60_000
        val sign = if (totalMins >= 0) '+' else '-'
        val absMins = abs(totalMins)
        val oh = absMins / 60
        val om = absMins % 60
        return "${pad(f.hours, 2)}:${pad(f.minutes, 2)}:${pad(f.seconds, 2)} GMT$sign${pad(oh, 2)}${pad(om, 2)}"
    }

    fun formatToString(epochMs: Double, offsetProvider: (Long) -> Int): String {
        if (epochMs.isNaN()) return "Invalid Date"
        return "${formatDateString(epochMs, offsetProvider)} ${formatTimeString(epochMs, offsetProvider)}"
    }

    fun parse(input: String, localOffsetProvider: (Long) -> Int): Double {
        val s = input.trim()
        if (s.isEmpty()) return Double.NaN
        parseIso(s, localOffsetProvider)?.let { return it }
        parseRfc2822OrJsString(s, localOffsetProvider)?.let { return it }
        return Double.NaN
    }

    private fun parseIso(s: String, localOffsetProvider: (Long) -> Int): Double? {
        val isoRegex = Regex(
            """^([+-]\d{6}|\d{4})(?:-(\d{2})(?:-(\d{2}))?)?(?:[T ](\d{2}):(\d{2})(?::(\d{2})(?:\.(\d+))?)?(Z|([+-])(\d{2}):?(\d{2}))?)?$"""
        )
        val m = isoRegex.matchEntire(s) ?: return null
        val g = m.groupValues
        val year = g[1].toIntOrNull() ?: return Double.NaN
        val hasMonth = g[2].isNotEmpty()
        val hasDay = g[3].isNotEmpty()
        val hasTime = g[4].isNotEmpty()
        val month = if (hasMonth) g[2].toInt() else 1
        val day = if (hasDay) g[3].toInt() else 1
        if (month !in 1..12 || day !in 1..daysInMonth(year, month)) return Double.NaN
        if (!hasTime) {
            val days = daysFromCivil(year.toLong(), month, day)
            return timeClip(days.toDouble() * MS_PER_DAY.toDouble())
        }
        val hour = g[4].toInt()
        val minute = g[5].toInt()
        val second = if (g[6].isNotEmpty()) g[6].toInt() else 0
        val ms = if (g[7].isNotEmpty()) {
            val frac = g[7].padEnd(3, '0').substring(0, 3)
            frac.toInt()
        } else 0
        if (hour !in 0..24 || minute !in 0..59 || second !in 0..59) return Double.NaN
        if (hour == 24 && (minute != 0 || second != 0 || ms != 0)) return Double.NaN
        val days = daysFromCivil(year.toLong(), month, day)
        val rawMs = days * MS_PER_DAY + hour * MS_PER_HOUR + minute * MS_PER_MINUTE + second * MS_PER_SECOND + ms
        val tz = g[8]
        return when {
            tz == "Z" -> timeClip(rawMs.toDouble())
            tz.isNotEmpty() -> {
                val sign = if (g[9] == "-") -1L else 1L
                val th = g[10].toInt()
                val tm = g[11].toInt()
                if (th > 23 || tm > 59) return Double.NaN
                val offsetMs = sign * (th * MS_PER_HOUR + tm * MS_PER_MINUTE)
                timeClip((rawMs - offsetMs).toDouble())
            }
            else -> localToUtcEpochMs(rawMs, localOffsetProvider)
        }
    }

    private fun parseRfc2822OrJsString(s: String, localOffsetProvider: (Long) -> Int): Double? {
        val cleaned = s.replace(Regex("""\([^)]*\)"""), " ").trim()
        val rfc1 = Regex(
            """^(?:[A-Za-z]{3},\s*)?(\d{1,2})\s+([A-Za-z]{3})\s+(\d{4})\s+(\d{2}):(\d{2})(?::(\d{2}))?(?:\s+(GMT|UTC|Z|([+-])(\d{2}):?(\d{2})))?$"""
        )
        val rfc2 = Regex(
            """^(?:[A-Za-z]{3}\s+)?([A-Za-z]{3})\s+(\d{1,2})\s+(\d{4})\s+(\d{2}):(\d{2})(?::(\d{2}))?(?:\s+(?:GMT|UTC)([+-]\d{2}:?\d{2})?|\s+([+-]\d{2}:?\d{2})|\s+(GMT|UTC|Z))?$"""
        )
        rfc1.matchEntire(cleaned)?.let { m ->
            val g = m.groupValues
            val day = g[1].toInt()
            val month = monthIndex(g[2]) ?: return null
            val year = g[3].toInt()
            val hour = g[4].toInt()
            val min = g[5].toInt()
            val sec = if (g[6].isNotEmpty()) g[6].toInt() else 0
            return buildFromParsed(year, month, day, hour, min, sec, g[7], g[8], g[9], g[10], localOffsetProvider)
        }
        rfc2.matchEntire(cleaned)?.let { m ->
            val g = m.groupValues
            val month = monthIndex(g[1]) ?: return null
            val day = g[2].toInt()
            val year = g[3].toInt()
            val hour = g[4].toInt()
            val min = g[5].toInt()
            val sec = if (g[6].isNotEmpty()) g[6].toInt() else 0
            val tzOff = g[7].ifEmpty { g[8] }
            return if (tzOff.isNotEmpty()) {
                val sign = if (tzOff[0] == '-') -1L else 1L
                val digits = tzOff.substring(1).replace(":", "")
                val th = digits.substring(0, 2).toInt()
                val tm = digits.substring(2, 4).toInt()
                val rawMs = daysFromCivil(year.toLong(), month, day) * MS_PER_DAY +
                    hour * MS_PER_HOUR + min * MS_PER_MINUTE + sec * MS_PER_SECOND
                timeClip((rawMs - sign * (th * MS_PER_HOUR + tm * MS_PER_MINUTE)).toDouble())
            } else if (g[9].isNotEmpty() || cleaned.contains("GMT") || cleaned.contains("UTC")) {
                val rawMs = daysFromCivil(year.toLong(), month, day) * MS_PER_DAY +
                    hour * MS_PER_HOUR + min * MS_PER_MINUTE + sec * MS_PER_SECOND
                timeClip(rawMs.toDouble())
            } else {
                val rawMs = daysFromCivil(year.toLong(), month, day) * MS_PER_DAY +
                    hour * MS_PER_HOUR + min * MS_PER_MINUTE + sec * MS_PER_SECOND
                localToUtcEpochMs(rawMs, localOffsetProvider)
            }
        }
        return null
    }

    private fun buildFromParsed(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        min: Int,
        sec: Int,
        tzAll: String,
        signStr: String,
        hhStr: String,
        mmStr: String,
        localOffsetProvider: (Long) -> Int
    ): Double {
        if (month !in 1..12 || day !in 1..daysInMonth(year, month)) return Double.NaN
        if (hour !in 0..23 || min !in 0..59 || sec !in 0..59) return Double.NaN
        val rawMs = daysFromCivil(year.toLong(), month, day) * MS_PER_DAY +
            hour * MS_PER_HOUR + min * MS_PER_MINUTE + sec * MS_PER_SECOND
        return when {
            tzAll == "GMT" || tzAll == "UTC" || tzAll == "Z" -> timeClip(rawMs.toDouble())
            signStr.isNotEmpty() -> {
                val sign = if (signStr == "-") -1L else 1L
                val th = hhStr.toInt()
                val tm = mmStr.toInt()
                if (th > 23 || tm > 59) return Double.NaN
                timeClip((rawMs - sign * (th * MS_PER_HOUR + tm * MS_PER_MINUTE)).toDouble())
            }
            else -> localToUtcEpochMs(rawMs, localOffsetProvider)
        }
    }

    private fun monthIndex(abbr: String): Int? {
        for (i in MONTH_NAMES.indices) {
            if (MONTH_NAMES[i].equals(abbr, ignoreCase = true)) return i + 1
        }
        return null
    }

    fun daysFromCivil(y: Long, m: Int, d: Int): Long {
        val adjY = y - if (m <= 2) 1L else 0L
        val era = (if (adjY >= 0L) adjY else adjY - 399L) / 400L
        val yoe = adjY - era * 400L
        val doy = (153L * (m + if (m > 2) -3 else 9) + 2L) / 5L + d - 1L
        val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
        return era * 146097L + doe - 719468L
    }

    private fun civilFromDays(z: Long): Triple<Long, Int, Int> {
        val shifted = z + 719468L
        val era = (if (shifted >= 0L) shifted else shifted - 146096L) / 146097L
        val doe = shifted - era * 146097L
        val yoe = (doe - doe / 1460L + doe / 36524L - doe / 146096L) / 365L
        val y = yoe + era * 400L
        val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
        val mp = (5L * doy + 2L) / 153L
        val d = (doy - (153L * mp + 2L) / 5L + 1L).toInt()
        val m = (mp + if (mp < 10L) 3L else -9L).toInt()
        return Triple(y + if (m <= 2) 1L else 0L, m, d)
    }

    private fun daysInMonth(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if ((year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)) 29 else 28
        else -> 0
    }

    private fun floorDiv(a: Long, b: Long): Long {
        var r = a / b
        if ((a xor b) < 0L && r * b != a) r--
        return r
    }

    private fun floorMod(a: Long, b: Long): Long = a - floorDiv(a, b) * b

    private fun pad(value: Int, width: Int): String = value.toString().padStart(width, '0')

    private fun formatSignedYear4(year: Int): String =
        if (year < 0) "-" + (-year).toString().padStart(4, '0') else year.toString().padStart(4, '0')
}
