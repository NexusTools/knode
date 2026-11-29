package com.nexustools.knode.ftp.common

/**
 * Parsers and formatters for RFC 3659 `MLSD`/`MLST`, UNIX `ls -l`, and DOS/IIS `LIST` outputs,
 * plus RFC 3659 `YYYYMMDDHHMMSS(.sss)?` UTC timestamps.
 */
object FtpListParser {
    private val MONTH_MAP = mapOf(
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4,
        "may" to 5, "jun" to 6, "jul" to 7, "aug" to 8,
        "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12
    )

    private val UNIX_REGEX = Regex(
        """^([bcdlsp-])([rwxstST-]{9})\s+\d+\s+(\S+)\s+(\S+)\s+(\d+)\s+([A-Za-z]{3})\s+(\d{1,2})\s+(\d{4}|\d{1,2}:\d{2})\s+(.+)$"""
    )

    private val DOS_REGEX = Regex(
        """^(\d{2}-\d{2}-\d{2,4})\s+(\d{1,2}:\d{2}(?:AM|PM)?)\s+(<DIR>|\d+)\s+(.+)$""",
        RegexOption.IGNORE_CASE
    )

    fun parseList(listing: String): List<FtpFileEntry> {
        val entries = mutableListOf<FtpFileEntry>()
        for (rawLine in listing.lineSequence()) {
            val line = rawLine.trimEnd('\r')
            if (line.isBlank()) continue
            if (line.startsWith("total ", ignoreCase = true) && line.substring(6).trim().all { it.isDigit() }) {
                continue
            }
            val parsed = parseUnixLine(line) ?: parseDosLine(line) ?: parseMlsxLine(line)
            if (parsed != null) {
                entries.add(parsed)
            }
        }
        return entries
    }

    fun parseMlsd(listing: String): List<FtpFileEntry> {
        val entries = mutableListOf<FtpFileEntry>()
        for (rawLine in listing.lineSequence()) {
            val line = rawLine.trimEnd('\r')
            if (line.isBlank()) continue
            parseMlsxLine(line)?.let { entries.add(it) }
        }
        return entries
    }

    fun parseMlst(reply: FtpReply): FtpFileEntry? {
        for (line in reply.lines) {
            val trimmed = line.trim()
            if (trimmed.contains('=') && trimmed.contains(';')) {
                parseMlsxLine(trimmed)?.let { return it }
            }
        }
        return null
    }

    fun parseMlsxLine(line: String): FtpFileEntry? {
        val clean = line.trimStart()
        val spaceIdx = clean.indexOf(' ')
        if (spaceIdx <= 0) return null
        val factsPart = clean.substring(0, spaceIdx)
        val namePart = clean.substring(spaceIdx + 1)
        if (!factsPart.contains('=')) return null

        val facts = linkedMapOf<String, String>()
        for (token in factsPart.split(';')) {
            if (token.isEmpty()) continue
            val eq = token.indexOf('=')
            if (eq > 0) {
                val key = token.substring(0, eq).trim().lowercase()
                val value = token.substring(eq + 1).trim()
                facts[key] = value
            }
        }
        if (facts.isEmpty()) return null

        val typeStr = facts["type"]?.lowercase()
        val type = when {
            typeStr == null -> FtpFileType.UNKNOWN
            typeStr == "file" -> FtpFileType.FILE
            typeStr == "dir" -> FtpFileType.DIRECTORY
            typeStr == "cdir" -> FtpFileType.CURRENT_DIR
            typeStr == "pdir" -> FtpFileType.PARENT_DIR
            typeStr.startsWith("os.unix=slink") || typeStr == "slink" -> FtpFileType.SYMLINK
            else -> FtpFileType.UNKNOWN
        }
        val symlinkTarget = if (typeStr != null && typeStr.startsWith("os.unix=slink:")) {
            typeStr.substringAfter("os.unix=slink:")
        } else {
            null
        }
        val size = (facts["size"] ?: facts["sizd"])?.toLongOrNull() ?: 0L
        val modRaw = facts["modify"]
        val modEpoch = modRaw?.let(::parseMdtmTimestamp)
        val perm = facts["perm"] ?: facts["unix.mode"]
        val owner = facts["unix.ownername"] ?: facts["unix.owner"] ?: facts["unix.uid"]
        val group = facts["unix.groupname"] ?: facts["unix.group"] ?: facts["unix.gid"]
        return FtpFileEntry(
            name = namePart,
            type = type,
            size = size,
            modifiedAt = modEpoch,
            modifiedAtRaw = modRaw,
            permissions = perm,
            owner = owner,
            group = group,
            symlinkTarget = symlinkTarget,
            facts = facts
        )
    }

    fun parseUnixLine(line: String): FtpFileEntry? {
        val match = UNIX_REGEX.matchEntire(line.trimStart()) ?: return null
        val typeChar = match.groupValues[1][0]
        val perms = match.groupValues[2]
        val owner = match.groupValues[3]
        val group = match.groupValues[4]
        val size = match.groupValues[5].toLongOrNull() ?: 0L
        val monthStr = match.groupValues[6]
        val dayStr = match.groupValues[7]
        val timeOrYear = match.groupValues[8]
        val rawName = match.groupValues[9]

        var name = rawName
        var symlinkTarget: String? = null
        val type = when (typeChar) {
            'd' -> when (rawName) {
                "." -> FtpFileType.CURRENT_DIR
                ".." -> FtpFileType.PARENT_DIR
                else -> FtpFileType.DIRECTORY
            }
            'l' -> {
                val arrowIdx = rawName.indexOf(" -> ")
                if (arrowIdx >= 0) {
                    name = rawName.substring(0, arrowIdx)
                    symlinkTarget = rawName.substring(arrowIdx + 4)
                }
                FtpFileType.SYMLINK
            }
            '-' -> FtpFileType.FILE
            else -> FtpFileType.UNKNOWN
        }

        val modEpoch = parseUnixDateEpoch(monthStr, dayStr, timeOrYear)
        return FtpFileEntry(
            name = name,
            type = type,
            size = size,
            modifiedAt = modEpoch,
            modifiedAtRaw = "$monthStr $dayStr $timeOrYear",
            permissions = perms,
            owner = owner,
            group = group,
            symlinkTarget = symlinkTarget
        )
    }

    fun parseDosLine(line: String): FtpFileEntry? {
        val match = DOS_REGEX.matchEntire(line.trim()) ?: return null
        val datePart = match.groupValues[1]
        val timePart = match.groupValues[2]
        val sizeOrDir = match.groupValues[3]
        val name = match.groupValues[4]
        val isDir = sizeOrDir.equals("<DIR>", ignoreCase = true)
        val size = if (isDir) 0L else sizeOrDir.toLongOrNull() ?: 0L
        val modEpoch = parseDosDateEpoch(datePart, timePart)
        return FtpFileEntry(
            name = name,
            type = if (isDir) FtpFileType.DIRECTORY else FtpFileType.FILE,
            size = size,
            modifiedAt = modEpoch,
            modifiedAtRaw = "$datePart $timePart"
        )
    }

    fun formatUnixLine(entry: FtpFileEntry): String {
        val typeChar = when (entry.type) {
            FtpFileType.DIRECTORY, FtpFileType.CURRENT_DIR, FtpFileType.PARENT_DIR -> 'd'
            FtpFileType.SYMLINK -> 'l'
            else -> '-'
        }
        val perms = entry.permissions?.let {
            if (it.length == 10) it else "$typeChar${it.take(9).padEnd(9, '-')}"
        } ?: if (typeChar == 'd') "drwxr-xr-x" else "-rw-r--r--"
        val owner = entry.owner ?: "ftp"
        val group = entry.group ?: "ftp"
        val linkPart = if (entry.type == FtpFileType.SYMLINK && entry.symlinkTarget != null) {
            "${entry.name} -> ${entry.symlinkTarget}"
        } else {
            entry.name
        }
        return "$perms 1 $owner $group ${entry.size.toString().padStart(10)} Jan 01 00:00 $linkPart"
    }

    fun formatMlsxLine(entry: FtpFileEntry): String {
        val factParts = mutableListOf<String>()
        val typeFact = when (entry.type) {
            FtpFileType.FILE -> "file"
            FtpFileType.DIRECTORY -> "dir"
            FtpFileType.CURRENT_DIR -> "cdir"
            FtpFileType.PARENT_DIR -> "pdir"
            FtpFileType.SYMLINK -> if (entry.symlinkTarget != null) "OS.unix=slink:${entry.symlinkTarget}" else "OS.unix=slink"
            FtpFileType.UNKNOWN -> "file"
        }
        factParts.add("type=$typeFact")
        if (entry.type == FtpFileType.FILE) {
            factParts.add("size=${entry.size}")
        } else if (entry.type == FtpFileType.DIRECTORY) {
            factParts.add("sizd=${entry.size}")
        }
        val mod = entry.modifiedAtRaw ?: entry.modifiedAt?.let(::formatMlsxTimestamp)
        if (mod != null) {
            factParts.add("modify=$mod")
        }
        entry.permissions?.let { factParts.add("perm=$it") }
        return "${factParts.joinToString(";")}; ${entry.name}"
    }

    fun parseMdtmTimestamp(value: String): Long? {
        val clean = value.trim()
        if (clean.length < 14) return null
        val year = clean.substring(0, 4).toIntOrNull() ?: return null
        val month = clean.substring(4, 6).toIntOrNull() ?: return null
        val day = clean.substring(6, 8).toIntOrNull() ?: return null
        val hour = clean.substring(8, 10).toIntOrNull() ?: return null
        val minute = clean.substring(10, 12).toIntOrNull() ?: return null
        val second = clean.substring(12, 14).toIntOrNull() ?: return null
        val millis = if (clean.length > 15 && clean[14] == '.') {
            clean.substring(15).take(3).padEnd(3, '0').toIntOrNull() ?: 0
        } else {
            0
        }
        return utcToEpochMillis(year, month, day, hour, minute, second, millis)
    }

    fun formatMlsxTimestamp(epochMs: Long): String {
        val totalSeconds = floorDiv(epochMs, 1000L)
        val second = floorMod(totalSeconds, 60L).toInt()
        val totalMinutes = floorDiv(totalSeconds, 60L)
        val minute = floorMod(totalMinutes, 60L).toInt()
        val totalHours = floorDiv(totalMinutes, 60L)
        val hour = floorMod(totalHours, 24L).toInt()
        val daysSinceEpoch = floorDiv(totalHours, 24L)
        val (year, month, day) = civilFromDays(daysSinceEpoch)
        return buildString(14) {
            append(year.toString().padStart(4, '0'))
            append(month.toString().padStart(2, '0'))
            append(day.toString().padStart(2, '0'))
            append(hour.toString().padStart(2, '0'))
            append(minute.toString().padStart(2, '0'))
            append(second.toString().padStart(2, '0'))
        }
    }

    private fun parseUnixDateEpoch(monthStr: String, dayStr: String, timeOrYear: String): Long? {
        val month = MONTH_MAP[monthStr.lowercase()] ?: return null
        val day = dayStr.toIntOrNull() ?: return null
        return if (timeOrYear.contains(':')) {
            val parts = timeOrYear.split(':')
            val hour = parts.getOrNull(0)?.toIntOrNull() ?: 0
            val min = parts.getOrNull(1)?.toIntOrNull() ?: 0
            utcToEpochMillis(2026, month, day, hour, min, 0, 0)
        } else {
            val year = timeOrYear.toIntOrNull() ?: return null
            utcToEpochMillis(year, month, day, 0, 0, 0, 0)
        }
    }

    private fun parseDosDateEpoch(datePart: String, timePart: String): Long? {
        val dParts = datePart.split('-')
        if (dParts.size != 3) return null
        val month = dParts[0].toIntOrNull() ?: return null
        val day = dParts[1].toIntOrNull() ?: return null
        val rawYear = dParts[2].toIntOrNull() ?: return null
        val year = if (dParts[2].length == 2) {
            if (rawYear >= 80) 1900 + rawYear else 2000 + rawYear
        } else {
            rawYear
        }
        val upperTime = timePart.uppercase()
        val isPm = upperTime.endsWith("PM")
        val isAm = upperTime.endsWith("AM")
        val hmStr = if (isPm || isAm) upperTime.dropLast(2) else upperTime
        val hm = hmStr.split(':')
        var hour = hm.getOrNull(0)?.toIntOrNull() ?: 0
        val min = hm.getOrNull(1)?.toIntOrNull() ?: 0
        if (isPm && hour < 12) hour += 12
        if (isAm && hour == 12) hour = 0
        return utcToEpochMillis(year, month, day, hour, min, 0, 0)
    }

    private fun utcToEpochMillis(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int,
        millis: Int
    ): Long {
        val days = daysFromCivil(year, month, day)
        val totalSec = days * 86_400L + hour * 3_600L + minute * 60L + second
        return totalSec * 1000L + millis
    }

    private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = if (month <= 2) year - 1 else year
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val mPrime = month + if (month > 2) -3 else 9
        val doy = (153 * mPrime + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097L + doe - 719_468L
    }

    private fun civilFromDays(zInput: Long): Triple<Int, Int, Int> {
        val z = zInput + 719_468L
        val era = (if (z >= 0) z else z - 146_096L) / 146_097L
        val doe = (z - era * 146_097L).toInt()
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val y = yoe + era.toInt() * 400
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = mp + if (mp < 10) 3 else -9
        val finalY = y + if (m <= 2) 1 else 0
        return Triple(finalY, m, d)
    }

    private fun floorDiv(a: Long, b: Long): Long {
        val q = a / b
        return if ((a xor b) < 0 && q * b != a) q - 1 else q
    }

    private fun floorMod(a: Long, b: Long): Long = a - floorDiv(a, b) * b
}
