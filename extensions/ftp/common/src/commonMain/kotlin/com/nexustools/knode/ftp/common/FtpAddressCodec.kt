package com.nexustools.knode.ftp.common

/**
 * Encodes and decodes RFC 959 `PASV`/`PORT` `(h1,h2,h3,h4,p1,p2)` and RFC 2428
 * `EPSV`/`EPRT` (`|1|ipv4|port|` and `|2|ipv6|port|`) data-channel address tokens.
 */
object FtpAddressCodec {
    data class Endpoint(
        val host: String,
        val port: Int,
        val family: Int = if (':' in host) 2 else 1
    )

    private val PASV_REGEX = Regex("""(\d{1,3}),(\d{1,3}),(\d{1,3}),(\d{1,3}),(\d{1,3}),(\d{1,3})""")

    fun encodePasv(host: String, port: Int): String {
        val octets = host.split('.')
        if (octets.size != 4 || octets.any { it.toIntOrNull()?.let { v -> v !in 0..255 } != false }) {
            throw FtpException("PASV requires a valid IPv4 address, got '$host'")
        }
        if (port !in 1..65535) {
            throw FtpException("PASV port out of range: $port")
        }
        val p1 = (port ushr 8) and 0xFF
        val p2 = port and 0xFF
        return "${octets[0]},${octets[1]},${octets[2]},${octets[3]},$p1,$p2"
    }

    fun formatPasvReply(host: String, port: Int): FtpReply {
        val tuple = encodePasv(host, port)
        return FtpReply.single(FtpReplyCode.ENTERING_PASSIVE_MODE.code, "Entering Passive Mode ($tuple).")
    }

    fun decodePasv(text: String): Endpoint {
        val match = PASV_REGEX.find(text)
            ?: throw FtpException("Cannot parse PASV address from '$text'")
        val h1 = match.groupValues[1].toInt()
        val h2 = match.groupValues[2].toInt()
        val h3 = match.groupValues[3].toInt()
        val h4 = match.groupValues[4].toInt()
        val p1 = match.groupValues[5].toInt()
        val p2 = match.groupValues[6].toInt()
        if (h1 > 255 || h2 > 255 || h3 > 255 || h4 > 255 || p1 > 255 || p2 > 255) {
            throw FtpException("PASV tuple component out of range in '$text'")
        }
        val port = (p1 shl 8) or p2
        return Endpoint("$h1.$h2.$h3.$h4", port, family = 1)
    }

    fun encodePort(host: String, port: Int): String = encodePasv(host, port)

    fun decodePort(arg: String): Endpoint = decodePasv(arg)

    fun encodeEpsv(port: Int, delimiter: Char = '|'): String {
        if (port !in 1..65535) {
            throw FtpException("EPSV port out of range: $port")
        }
        return "$delimiter$delimiter$delimiter$port$delimiter"
    }

    fun formatEpsvReply(port: Int): FtpReply =
        FtpReply.single(
            FtpReplyCode.ENTERING_EXTENDED_PASSIVE_MODE.code,
            "Entering Extended Passive Mode (${encodeEpsv(port)})"
        )

    fun decodeEpsv(text: String): Int {
        val openParen = text.indexOf('(')
        val closeParen = text.lastIndexOf(')')
        val inner = if (openParen >= 0 && closeParen > openParen) {
            text.substring(openParen + 1, closeParen)
        } else {
            text.trim()
        }
        if (inner.length < 5) {
            throw FtpException("Malformed EPSV payload: '$text'")
        }
        val delim = inner[0]
        val parts = inner.split(delim)
        // For "|||5000|" -> ["", "", "", "5000", ""]
        if (parts.size < 5) {
            throw FtpException("Invalid EPSV delimiter syntax in '$text'")
        }
        val port = parts[3].toIntOrNull()
            ?: throw FtpException("Invalid EPSV port in '$text'")
        if (port !in 1..65535) {
            throw FtpException("EPSV port out of range: $port")
        }
        return port
    }

    fun encodeEprt(
        host: String,
        port: Int,
        family: Int = if (':' in host) 2 else 1,
        delimiter: Char = '|'
    ): String {
        if (family != 1 && family != 2) {
            throw FtpException("Unsupported EPRT address family $family")
        }
        if (port !in 1..65535) {
            throw FtpException("EPRT port out of range: $port")
        }
        return "$delimiter$family$delimiter$host$delimiter$port$delimiter"
    }

    fun decodeEprt(arg: String): Endpoint {
        val trimmed = arg.trim()
        if (trimmed.length < 7) {
            throw FtpException("Malformed EPRT argument: '$arg'")
        }
        val delim = trimmed[0]
        val parts = trimmed.split(delim)
        if (parts.size < 5) {
            throw FtpException("Invalid EPRT syntax: '$arg'")
        }
        val family = parts[1].toIntOrNull()
            ?: throw FtpException("Invalid EPRT family in '$arg'")
        if (family != 1 && family != 2) {
            throw FtpException("Unsupported EPRT family $family in '$arg'")
        }
        val host = parts[2].trim()
        if (host.isEmpty()) {
            throw FtpException("Empty EPRT host in '$arg'")
        }
        val port = parts[3].toIntOrNull()
            ?: throw FtpException("Invalid EPRT port in '$arg'")
        if (port !in 1..65535) {
            throw FtpException("EPRT port out of range: $port")
        }
        return Endpoint(host = host, port = port, family = family)
    }
}
