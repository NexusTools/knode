package com.nexustools.knode.fetchcache

/**
 * Pure-Kotlin RFC 9110 §5.6.7 HTTP-date parser and formatter supporting
 * IMF-fixdate, obsolete RFC 850, and ANSI C `asctime()` formats.
 */
object HttpDateParser {
    private val monthNames = listOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    )
    private val monthMap = monthNames.mapIndexed { idx, m -> m.lowercase() to (idx + 1) }.toMap()
    private val weekdayNames = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    private val shortWeekdays = setOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
    private val longWeekdays = setOf(
        "sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday"
    )

    fun parse(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        val trimmed = value.trim()
        return parseImfFixdate(trimmed)
            ?: parseRfc850(trimmed)
            ?: parseAsctime(trimmed)
    }

    fun formatImfFixdate(epochMs: Long): String {
        val totalSeconds = floorDiv(epochMs, 1000L)
        val totalDays = floorDiv(totalSeconds, 86_400L)
        val secOfDay = (totalSeconds - totalDays * 86_400L).toInt()
        val hour = secOfDay / 3600
        val minute = (secOfDay % 3600) / 60
        val second = secOfDay % 60

        val (year, month, day) = civilFromDays(totalDays)
        // 1970-01-01 was Thursday (index 4)
        val dowIdx = (((totalDays + 4L) % 7L + 7L) % 7L).toInt()
        val dow = weekdayNames[dowIdx]
        val mon = monthNames[month - 1]
        return "$dow, ${pad2(day)} $mon ${year.toString().padStart(4, '0')} ${pad2(hour)}:${pad2(minute)}:${pad2(second)} GMT"
    }

    private fun parseImfFixdate(input: String): Long? {
        // e.g. "Sun, 06 Nov 1994 08:49:37 GMT"
        val commaIdx = input.indexOf(',')
        if (commaIdx <= 0) return null
        val dow = input.substring(0, commaIdx).trim().lowercase()
        if (dow !in shortWeekdays) return null
        val rest = input.substring(commaIdx + 1).trim()
        val parts = rest.split(Regex("\\s+"))
        if (parts.size != 5) return null
        if (!parts[4].equals("GMT", ignoreCase = true) && !parts[4].equals("UTC", ignoreCase = true)) return null
        val day = parts[0].toIntOrNull() ?: return null
        val month = monthMap[parts[1].lowercase()] ?: return null
        val year = if (parts[2].length == 4) parts[2].toIntOrNull() ?: return null else return null
        val (hour, minute, second) = parseHms(parts[3]) ?: return null
        return toEpochMs(year, month, day, hour, minute, second)
    }

    private fun parseRfc850(input: String): Long? {
        // e.g. "Sunday, 06-Nov-94 08:49:37 GMT"
        val commaIdx = input.indexOf(',')
        if (commaIdx <= 0) return null
        val dow = input.substring(0, commaIdx).trim().lowercase()
        if (dow !in longWeekdays) return null
        val rest = input.substring(commaIdx + 1).trim()
        val parts = rest.split(Regex("\\s+"))
        if (parts.size != 3) return null
        if (!parts[2].equals("GMT", ignoreCase = true) && !parts[2].equals("UTC", ignoreCase = true)) return null
        val dateParts = parts[0].split('-')
        if (dateParts.size != 3) return null
        val day = dateParts[0].toIntOrNull() ?: return null
        val month = monthMap[dateParts[1].lowercase()] ?: return null
        val rawYear = if (dateParts[2].length == 2) dateParts[2].toIntOrNull() ?: return null else return null
        val year = if (rawYear < 70) 2000 + rawYear else 1900 + rawYear
        val (hour, minute, second) = parseHms(parts[1]) ?: return null
        return toEpochMs(year, month, day, hour, minute, second)
    }

    private fun parseAsctime(input: String): Long? {
        // e.g. "Sun Nov  6 08:49:37 1994"
        val parts = input.split(Regex("\\s+"))
        if (parts.size != 5) return null
        if (parts[0].lowercase() !in shortWeekdays) return null
        val month = monthMap[parts[1].lowercase()] ?: return null
        val day = parts[2].toIntOrNull() ?: return null
        val (hour, minute, second) = parseHms(parts[3]) ?: return null
        val year = if (parts[4].length == 4) parts[4].toIntOrNull() ?: return null else return null
        return toEpochMs(year, month, day, hour, minute, second)
    }

    private fun parseHms(hms: String): Triple<Int, Int, Int>? {
        val parts = hms.split(':')
        if (parts.size != 3) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val s = parts[2].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59 || s !in 0..60) return null
        return Triple(h, m, s.coerceAtMost(59))
    }

    private fun toEpochMs(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Long? {
        if (month !in 1..12) return null
        val maxDay = daysInMonth(year, month)
        if (day !in 1..maxDay) return null
        val days = daysFromCivil(year, month, day)
        val totalSeconds = days * 86_400L + hour * 3600L + minute * 60L + second
        return totalSeconds * 1000L
    }

    private fun isLeapYear(year: Int): Boolean =
        (year % 4 == 0) && (year % 100 != 0 || year % 400 == 0)

    private fun daysInMonth(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if (isLeapYear(year)) 29 else 28
        else -> 0
    }

    private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = year.toLong() - if (month <= 2) 1L else 0L
        val era = floorDiv(y, 400L)
        val yoe = y - era * 400L
        val m = month.toLong()
        val doy = (153L * (m + if (m > 2L) -3L else 9L) + 2L) / 5L + day.toLong() - 1L
        val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
        return era * 146_097L + doe - 719_468L
    }

    private fun civilFromDays(daysSinceEpoch: Long): Triple<Int, Int, Int> {
        val z = daysSinceEpoch + 719_468L
        val era = floorDiv(z, 146_097L)
        val doe = z - era * 146_097L
        val yoe = (doe - doe / 1460L + doe / 36_524L - doe / 146_096L) / 365L
        val y = yoe + era * 400L
        val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
        val mp = (5L * doy + 2L) / 153L
        val d = (doy - (153L * mp + 2L) / 5L + 1L).toInt()
        val m = (mp + if (mp < 10L) 3L else -9L).toInt()
        val year = (y + if (m <= 2) 1L else 0L).toInt()
        return Triple(year, m, d)
    }

    private fun floorDiv(a: Long, b: Long): Long {
        var q = a / b
        if ((a xor b) < 0L && q * b != a) q--
        return q
    }

    private fun pad2(v: Int): String = v.toString().padStart(2, '0')
}
