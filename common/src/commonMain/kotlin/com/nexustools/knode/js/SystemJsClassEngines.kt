@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.nexustools.knode.js

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.loop.knodeMonotonicNanos
import com.nexustools.knode.model.KNodePerformanceEntry
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Clock

internal class SystemDateState(
    initialMillis: Double,
    private val localOffsetProvider: (Long) -> Int
) {
    private var epochMs: Double = EcmaDateMath.timeClip(initialMillis)

    fun getTime(): Double = epochMs

    fun getTimezoneOffset(): Int {
        if (epochMs.isNaN()) return 0
        return -(localOffsetProvider(epochMs.toLong()) / 60_000)
    }

    private fun localFields(): EcmaDateMath.Fields? {
        if (epochMs.isNaN()) return null
        return EcmaDateMath.decompose(EcmaDateMath.utcToLocalEpochMs(epochMs.toLong(), localOffsetProvider))
    }

    private fun utcFields(): EcmaDateMath.Fields? {
        if (epochMs.isNaN()) return null
        return EcmaDateMath.decompose(epochMs.toLong())
    }

    fun getFullYear(): Int = localFields()?.year ?: 0
    fun getMonth(): Int = localFields()?.month ?: 0
    fun getDate(): Int = localFields()?.day ?: 0
    fun getDay(): Int = localFields()?.weekday ?: 0
    fun getHours(): Int = localFields()?.hours ?: 0
    fun getMinutes(): Int = localFields()?.minutes ?: 0
    fun getSeconds(): Int = localFields()?.seconds ?: 0
    fun getMilliseconds(): Int = localFields()?.milliseconds ?: 0

    fun getUTCFullYear(): Int = utcFields()?.year ?: 0
    fun getUTCMonth(): Int = utcFields()?.month ?: 0
    fun getUTCDate(): Int = utcFields()?.day ?: 0
    fun getUTCDay(): Int = utcFields()?.weekday ?: 0
    fun getUTCHours(): Int = utcFields()?.hours ?: 0
    fun getUTCMinutes(): Int = utcFields()?.minutes ?: 0
    fun getUTCSeconds(): Int = utcFields()?.seconds ?: 0
    fun getUTCMilliseconds(): Int = utcFields()?.milliseconds ?: 0

    fun setTime(time: Double): Double {
        epochMs = EcmaDateMath.timeClip(time)
        return epochMs
    }

    fun setFullYear(year: Int, month: Int, day: Int): Double = setLocalParts(year = year, month = month, day = day)
    fun setMonth(month: Int, day: Int): Double = setLocalParts(month = month, day = day)
    fun setDate(day: Int): Double = setLocalParts(day = day)
    fun setHours(hours: Int, minutes: Int, seconds: Int, milliseconds: Int): Double =
        setLocalParts(hours = hours, minutes = minutes, seconds = seconds, milliseconds = milliseconds)

    fun setMinutes(minutes: Int, seconds: Int, milliseconds: Int): Double =
        setLocalParts(minutes = minutes, seconds = seconds, milliseconds = milliseconds)

    fun setSeconds(seconds: Int, milliseconds: Int): Double =
        setLocalParts(seconds = seconds, milliseconds = milliseconds)

    fun setMilliseconds(milliseconds: Int): Double = setLocalParts(milliseconds = milliseconds)

    fun setUTCFullYear(year: Int, month: Int, day: Int): Double = setUtcParts(year = year, month = month, day = day)
    fun setUTCMonth(month: Int, day: Int): Double = setUtcParts(month = month, day = day)
    fun setUTCDate(day: Int): Double = setUtcParts(day = day)
    fun setUTCHours(hours: Int, minutes: Int, seconds: Int, milliseconds: Int): Double =
        setUtcParts(hours = hours, minutes = minutes, seconds = seconds, milliseconds = milliseconds)

    fun setUTCMinutes(minutes: Int, seconds: Int, milliseconds: Int): Double =
        setUtcParts(minutes = minutes, seconds = seconds, milliseconds = milliseconds)

    fun setUTCSeconds(seconds: Int, milliseconds: Int): Double =
        setUtcParts(seconds = seconds, milliseconds = milliseconds)

    fun setUTCMilliseconds(milliseconds: Int): Double = setUtcParts(milliseconds = milliseconds)

    private fun setLocalParts(
        year: Int? = null,
        month: Int? = null,
        day: Int? = null,
        hours: Int? = null,
        minutes: Int? = null,
        seconds: Int? = null,
        milliseconds: Int? = null
    ): Double {
        val f = localFields() ?: EcmaDateMath.decompose(0L)
        val localMs = EcmaDateMath.makeDate(
            year = year ?: f.year,
            month = month ?: f.month,
            day = day ?: f.day,
            hours = hours ?: f.hours,
            minutes = minutes ?: f.minutes,
            seconds = seconds ?: f.seconds,
            milliseconds = milliseconds ?: f.milliseconds
        )
        if (localMs.isNaN()) {
            epochMs = Double.NaN
            return Double.NaN
        }
        epochMs = EcmaDateMath.localToUtcEpochMs(localMs.toLong(), localOffsetProvider)
        return epochMs
    }

    private fun setUtcParts(
        year: Int? = null,
        month: Int? = null,
        day: Int? = null,
        hours: Int? = null,
        minutes: Int? = null,
        seconds: Int? = null,
        milliseconds: Int? = null
    ): Double {
        val f = utcFields() ?: EcmaDateMath.decompose(0L)
        epochMs = EcmaDateMath.makeDate(
            year = year ?: f.year,
            month = month ?: f.month,
            day = day ?: f.day,
            hours = hours ?: f.hours,
            minutes = minutes ?: f.minutes,
            seconds = seconds ?: f.seconds,
            milliseconds = milliseconds ?: f.milliseconds
        )
        return epochMs
    }

    fun toISOString(): String = EcmaDateMath.formatIso(epochMs)
    fun toUTCString(): String = EcmaDateMath.formatUtcString(epochMs)
    fun toJSON(): String? = if (epochMs.isNaN()) null else EcmaDateMath.formatIso(epochMs)
    fun toDateString(): String = EcmaDateMath.formatDateString(epochMs, localOffsetProvider)
    fun toTimeString(): String = EcmaDateMath.formatTimeString(epochMs, localOffsetProvider)
    override fun toString(): String = EcmaDateMath.formatToString(epochMs, localOffsetProvider)
}

internal class SystemRegExpEngine(
    rawPattern: String,
    rawFlags: String
) {
    val source: String = if (rawPattern.isEmpty()) "(?:)" else rawPattern
    val flags: String
    val global: Boolean
    val ignoreCase: Boolean
    val multiline: Boolean
    val dotAll: Boolean
    val unicode: Boolean
    val sticky: Boolean
    var lastIndex: Int = 0

    private val compiled: Regex
    private val namedGroupNames: List<String>

    init {
        var g = false
        var i = false
        var m = false
        var s = false
        var u = false
        var y = false
        for (ch in rawFlags) {
            when (ch) {
                'g' -> if (g) throw SyntaxError("Invalid flags supplied to RegExp constructor '$rawFlags'") else g = true
                'i' -> if (i) throw SyntaxError("Invalid flags supplied to RegExp constructor '$rawFlags'") else i = true
                'm' -> if (m) throw SyntaxError("Invalid flags supplied to RegExp constructor '$rawFlags'") else m = true
                's' -> if (s) throw SyntaxError("Invalid flags supplied to RegExp constructor '$rawFlags'") else s = true
                'u' -> if (u) throw SyntaxError("Invalid flags supplied to RegExp constructor '$rawFlags'") else u = true
                'y' -> if (y) throw SyntaxError("Invalid flags supplied to RegExp constructor '$rawFlags'") else y = true
                else -> throw SyntaxError("Invalid flags supplied to RegExp constructor '$rawFlags'")
            }
        }
        global = g
        ignoreCase = i
        multiline = m
        dotAll = s
        unicode = u
        sticky = y
        flags = buildString {
            if (g) append('g')
            if (i) append('i')
            if (m) append('m')
            if (s) append('s')
            if (u) append('u')
            if (y) append('y')
        }
        val transformed = if (s) applyDotAll(source) else source
        val opts = buildSet {
            if (i) add(RegexOption.IGNORE_CASE)
            if (m) add(RegexOption.MULTILINE)
        }
        compiled = try {
            Regex(transformed, opts)
        } catch (t: Throwable) {
            throw SyntaxError("Invalid regular expression: /$source/$flags: ${t.message}", cause = t)
        }
        namedGroupNames = extractNamedGroupNames(source)
    }

    fun exec(str: String): SystemRegExpMatchData? {
        val searchFrom = if (global || sticky) lastIndex.coerceAtLeast(0) else 0
        if (searchFrom > str.length) {
            if (global || sticky) lastIndex = 0
            return null
        }
        val match = compiled.find(str, searchFrom)
        if (match == null || (sticky && match.range.first != searchFrom)) {
            if (global || sticky) lastIndex = 0
            return null
        }
        if (global || sticky) {
            lastIndex = match.range.last + 1
        }
        val groupsList = ArrayList<String?>(match.groups.size)
        for (idx in 0 until match.groups.size) {
            groupsList.add(match.groups[idx]?.value)
        }
        val namedMap = if (namedGroupNames.isEmpty()) {
            emptyMap()
        } else {
            val map = linkedMapOf<String, String?>()
            val named = match.groups as? MatchNamedGroupCollection
            for (name in namedGroupNames) {
                map[name] = named?.get(name)?.value
            }
            map
        }
        return SystemRegExpMatchData(
            index = match.range.first,
            input = str,
            groups = groupsList,
            namedGroups = namedMap
        )
    }

    fun test(str: String): Boolean = exec(str) != null

    private fun applyDotAll(pattern: String): String {
        val sb = StringBuilder(pattern.length)
        var inClass = false
        var escaped = false
        for (ch in pattern) {
            if (escaped) {
                sb.append(ch)
                escaped = false
                continue
            }
            when (ch) {
                '\\' -> {
                    sb.append(ch)
                    escaped = true
                }
                '[' -> {
                    inClass = true
                    sb.append(ch)
                }
                ']' -> {
                    inClass = false
                    sb.append(ch)
                }
                '.' -> sb.append(if (inClass) "." else "[\\s\\S]")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun extractNamedGroupNames(pattern: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        var inClass = false
        var escaped = false
        while (i < pattern.length) {
            val ch = pattern[i]
            if (escaped) {
                escaped = false
                i++
                continue
            }
            if (ch == '\\') {
                escaped = true
                i++
                continue
            }
            if (ch == '[') {
                inClass = true
                i++
                continue
            }
            if (ch == ']') {
                inClass = false
                i++
                continue
            }
            if (!inClass && i + 3 < pattern.length && pattern[i] == '(' && pattern[i + 1] == '?' && pattern[i + 2] == '<') {
                val next = pattern[i + 3]
                if (next != '=' && next != '!') {
                    val end = pattern.indexOf('>', i + 3)
                    if (end > i + 3) {
                        out.add(pattern.substring(i + 3, end))
                        i = end + 1
                        continue
                    }
                }
            }
            i++
        }
        return out
    }
}

internal class SystemRegExpMatchData(
    val index: Int,
    val input: String,
    val groups: List<String?>,
    val namedGroups: Map<String, String?>
)

internal class SystemHeadersState {
    private val map = linkedMapOf<String, MutableList<String>>()

    fun append(name: String, value: String) {
        val key = normalizeName(name)
        map.getOrPut(key) { mutableListOf() }.add(value.trim())
    }

    fun delete(name: String) {
        map.remove(normalizeName(name))
    }

    fun get(name: String): String? {
        val list = map[normalizeName(name)] ?: return null
        return if (list.isEmpty()) null else list.joinToString(", ")
    }

    fun has(name: String): Boolean = map.containsKey(normalizeName(name))

    fun set(name: String, value: String) {
        val key = normalizeName(name)
        map[key] = mutableListOf(value.trim())
    }

    fun entries(): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for ((k, list) in map.entries) {
            if (k == "set-cookie") {
                for (v in list) out.add(k to v)
            } else if (list.isNotEmpty()) {
                out.add(k to list.joinToString(", "))
            }
        }
        return out.sortedBy { it.first }
    }

    fun keys(): List<String> = entries().map { it.first }

    fun values(): List<String> = entries().map { it.second }

    fun getSetCookie(): List<String> = map["set-cookie"]?.toList() ?: emptyList()

    private fun normalizeName(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            throw TypeError("Invalid header name: '$name'")
        }
        return trimmed.lowercase()
    }
}

internal class SystemBlobState(
    val bytes: ByteArray,
    val type: String
) {
    val size: Long get() = bytes.size.toLong()

    fun slice(start: Long, end: Long, contentType: String): SystemBlobState {
        val len = bytes.size.toLong()
        val s = (if (start < 0L) max(0L, len + start) else min(len, start)).toInt()
        val e = (if (end < 0L) max(0L, len + end) else min(len, end)).toInt()
        val sliced = if (e <= s) ByteArray(0) else bytes.copyOfRange(s, e)
        return SystemBlobState(sliced, contentType.lowercase())
    }

    companion object {
        fun fromParts(parts: List<Any>, type: String, blobBytes: (Blob) -> ByteArray): SystemBlobState {
            if (parts.isEmpty()) return SystemBlobState(ByteArray(0), type.lowercase())
            val chunks = ArrayList<ByteArray>(parts.size)
            var total = 0
            for (part in parts) {
                val chunk = when (part) {
                    is String -> PureTextCodec.encodeUtf8(part)
                    is ByteArray -> part
                    is KNodeBuffer -> part.toByteArray()
                    is Blob -> blobBytes(part)
                    else -> PureTextCodec.encodeUtf8(part.toString())
                }
                chunks.add(chunk)
                total += chunk.size
            }
            val combined = ByteArray(total)
            var off = 0
            for (chunk in chunks) {
                chunk.copyInto(combined, off)
                off += chunk.size
            }
            return SystemBlobState(combined, type.lowercase())
        }
    }
}

internal class SystemFormDataState {
    private val entriesList = mutableListOf<Pair<String, FormDataEntry>>()

    fun append(name: String, value: FormDataEntry) {
        entriesList.add(name to value)
    }

    fun set(name: String, value: FormDataEntry) {
        var replaced = false
        val iter = entriesList.iterator()
        val updated = mutableListOf<Pair<String, FormDataEntry>>()
        while (iter.hasNext()) {
            val pair = iter.next()
            if (pair.first == name) {
                if (!replaced) {
                    updated.add(name to value)
                    replaced = true
                }
            } else {
                updated.add(pair)
            }
        }
        if (!replaced) updated.add(name to value)
        entriesList.clear()
        entriesList.addAll(updated)
    }

    fun delete(name: String) {
        entriesList.removeAll { it.first == name }
    }

    fun get(name: String): FormDataEntry? = entriesList.firstOrNull { it.first == name }?.second

    fun getAll(name: String): List<FormDataEntry> = entriesList.filter { it.first == name }.map { it.second }

    fun has(name: String): Boolean = entriesList.any { it.first == name }

    fun entries(): List<Pair<String, FormDataEntry>> = entriesList.toList()

    fun keys(): List<String> = entriesList.map { it.first }

    fun values(): List<FormDataEntry> = entriesList.map { it.second }
}

internal class SystemPerformanceState {
    private val lock = KNodePlatformLock()
    private val startNanos = knodeMonotonicNanos()
    val timeOrigin: Double = Clock.System.now().toEpochMilliseconds().toDouble()
    private val entries = mutableListOf<KNodePerformanceEntry>()

    fun now(): Double = (knodeMonotonicNanos() - startNanos).coerceAtLeast(0L).toDouble() / 1_000_000.0

    fun mark(name: String): KNodePerformanceEntry {
        val entry = KNodePerformanceEntry(
            name = name,
            entryType = "mark",
            startTime = now(),
            duration = 0.0
        )
        lock.withLock {
            entries.add(entry)
        }
        return entry
    }

    fun measure(name: String, startMark: String?, endMark: String?): KNodePerformanceEntry {
        val nowTime = now()
        val entry = lock.withLock {
            val start = if (startMark != null) {
                entries.lastOrNull { it.entryType == "mark" && it.name == startMark }?.startTime
                    ?: throw SyntaxError("Mark '$startMark' does not exist")
            } else {
                0.0
            }
            val end = if (endMark != null) {
                entries.lastOrNull { it.entryType == "mark" && it.name == endMark }?.startTime
                    ?: throw SyntaxError("Mark '$endMark' does not exist")
            } else {
                nowTime
            }
            val created = KNodePerformanceEntry(
                name = name,
                entryType = "measure",
                startTime = start,
                duration = end - start
            )
            entries.add(created)
            created
        }
        return entry
    }

    fun clearMarks(name: String?) {
        lock.withLock {
            entries.removeAll { it.entryType == "mark" && (name == null || it.name == name) }
        }
    }

    fun clearMeasures(name: String?) {
        lock.withLock {
            entries.removeAll { it.entryType == "measure" && (name == null || it.name == name) }
        }
    }

    fun getEntries(): List<KNodePerformanceEntry> = lock.withLock { entries.toList() }

    fun getEntriesByName(name: String, type: String?): List<KNodePerformanceEntry> = lock.withLock {
        entries.filter { it.name == name && (type == null || it.entryType == type) }
    }

    fun getEntriesByType(type: String): List<KNodePerformanceEntry> = lock.withLock {
        entries.filter { it.entryType == type }
    }
}
