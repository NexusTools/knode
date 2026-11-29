package com.nexustools.knode.modules.punycode

import com.nexustools.knode.api.KNodePunycodeModule
import com.nexustools.knode.exception.KNodeException

/**
 * RFC 3492 Punycode encoder, decoder, and IDNA domain converter implementing [KNodePunycodeModule].
 */
object KNodePunycode : KNodePunycodeModule {
    private const val BASE = 36
    private const val TMIN = 1
    private const val TMAX = 26
    private const val SKEW = 38
    private const val DAMP = 700
    private const val INITIAL_BIAS = 72
    private const val INITIAL_N = 128
    private const val DELIMITER = '-'
    private const val PUNYCODE_PREFIX = "xn--"

    private val NON_ASCII_REGEX = Regex("[^\\u0000-\\u007E]")
    private val SEPARATORS_REGEX = Regex("[\\u002E\\u3002\\uFF0E\\uFF61]")

    override val version: String = "2.3.1"

    val ucs2: PunycodeUcs2
        get() = PunycodeUcs2

    override fun decode(input: String): String {
        val output = ArrayList<Int>()
        val inputLength = input.length

        var basic = input.lastIndexOf(DELIMITER)
        if (basic < 0) {
            basic = 0
        }

        for (j in 0 until basic) {
            val cp = input[j].code
            if (cp >= 0x80) {
                throw KNodeException(
                    message = "Illegal non-ASCII input before delimiter in Punycode string",
                    code = "ERR_INVALID_ARG_VALUE"
                )
            }
            output.add(cp)
        }

        var n = INITIAL_N
        var i = 0
        var bias = INITIAL_BIAS
        var index = if (basic > 0) basic + 1 else 0

        while (index < inputLength) {
            val oldI = i
            var w = 1
            var k = BASE
            while (true) {
                if (index >= inputLength) {
                    throw KNodeException(
                        message = "Invalid Punycode input: unexpected end of string",
                        code = "ERR_INVALID_ARG_VALUE"
                    )
                }
                val digit = basicToDigit(input[index++].code)
                if (digit >= BASE) {
                    throw KNodeException(
                        message = "Invalid Punycode digit in input",
                        code = "ERR_INVALID_ARG_VALUE"
                    )
                }
                if (digit > (Int.MAX_VALUE - i) / w) {
                    throw KNodeException(
                        message = "Punycode integer overflow during decode",
                        code = "ERR_OUT_OF_RANGE"
                    )
                }
                i += digit * w
                val t = threshold(k, bias)
                if (digit < t) {
                    break
                }
                val baseMinusT = BASE - t
                if (w > Int.MAX_VALUE / baseMinusT) {
                    throw KNodeException(
                        message = "Punycode weight overflow during decode",
                        code = "ERR_OUT_OF_RANGE"
                    )
                }
                w *= baseMinusT
                k += BASE
            }

            val outLength = output.size + 1
            bias = adapt(i - oldI, outLength, oldI == 0)
            if (i / outLength > Int.MAX_VALUE - n) {
                throw KNodeException(
                    message = "Punycode code point overflow during decode",
                    code = "ERR_OUT_OF_RANGE"
                )
            }
            n += i / outLength
            i %= outLength
            output.add(i++, n)
        }

        return PunycodeUcs2.encode(output)
    }

    override fun encode(input: String): String {
        val output = StringBuilder()
        val inputPoints = PunycodeUcs2.decode(input)
        val inputLength = inputPoints.size

        var n = INITIAL_N
        var delta = 0
        var bias = INITIAL_BIAS

        for (currentValue in inputPoints) {
            if (currentValue < 0x80) {
                output.append(currentValue.toChar())
            }
        }

        val basicLength = output.length
        var handledCPCount = basicLength
        if (basicLength > 0) {
            output.append(DELIMITER)
        }

        while (handledCPCount < inputLength) {
            var m = Int.MAX_VALUE
            for (currentValue in inputPoints) {
                if (currentValue >= n && currentValue < m) {
                    m = currentValue
                }
            }

            val handledPlusOne = handledCPCount + 1
            if (m - n > (Int.MAX_VALUE - delta) / handledPlusOne) {
                throw KNodeException(
                    message = "Punycode integer overflow during encode",
                    code = "ERR_OUT_OF_RANGE"
                )
            }
            delta += (m - n) * handledPlusOne
            n = m

            for (currentValue in inputPoints) {
                if (currentValue < n) {
                    if (delta == Int.MAX_VALUE) {
                        throw KNodeException(
                            message = "Punycode integer overflow during encode",
                            code = "ERR_OUT_OF_RANGE"
                        )
                    }
                    delta++
                }
                if (currentValue == n) {
                    var q = delta
                    var k = BASE
                    while (true) {
                        val t = threshold(k, bias)
                        if (q < t) {
                            break
                        }
                        val qMinusT = q - t
                        val baseMinusT = BASE - t
                        output.append(digitToBasic(t + (qMinusT % baseMinusT)))
                        q = qMinusT / baseMinusT
                        k += BASE
                    }
                    output.append(digitToBasic(q))
                    bias = adapt(delta, handledPlusOne, handledCPCount == basicLength)
                    delta = 0
                    handledCPCount++
                }
            }

            delta++
            n++
        }

        return output.toString()
    }

    override fun toASCII(domain: String): String =
        mapDomain(domain) { label ->
            if (NON_ASCII_REGEX.containsMatchIn(label)) {
                PUNYCODE_PREFIX + encode(label)
            } else {
                label
            }
        }

    override fun toUnicode(domain: String): String =
        mapDomain(domain) { label ->
            if (label.startsWith(PUNYCODE_PREFIX, ignoreCase = true)) {
                decode(label.substring(PUNYCODE_PREFIX.length).lowercase())
            } else {
                label
            }
        }

    private fun mapDomain(domain: String, fn: (String) -> String): String {
        val parts = domain.split("@")
        val prefix = if (parts.size > 1) "${parts[0]}@" else ""
        val hostPart = if (parts.size > 1) parts.subList(1, parts.size).joinToString("@") else domain
        val normalized = hostPart.replace(SEPARATORS_REGEX, ".")
        val labels = normalized.split(".")
        return prefix + labels.joinToString(".") { label -> fn(label) }
    }

    private fun threshold(k: Int, bias: Int): Int = when {
        k <= bias -> TMIN
        k >= bias + TMAX -> TMAX
        else -> k - bias
    }

    private fun adapt(delta: Int, numPoints: Int, firstTime: Boolean): Int {
        var d = if (firstTime) delta / DAMP else delta ushr 1
        d += d / numPoints
        var k = 0
        val limit = ((BASE - TMIN) * TMAX) ushr 1
        while (d > limit) {
            d /= (BASE - TMIN)
            k += BASE
        }
        return k + (((BASE - TMIN + 1) * d) / (d + SKEW))
    }

    private fun basicToDigit(codePoint: Int): Int = when {
        codePoint in 0x30..0x39 -> codePoint - 22
        codePoint in 0x41..0x5A -> codePoint - 0x41
        codePoint in 0x61..0x7A -> codePoint - 0x61
        else -> BASE
    }

    private fun digitToBasic(digit: Int): Char {
        val cp = digit + 22 + (if (digit < 26) 75 else 0)
        return cp.toChar()
    }
}
