package com.santiago43rus.rupoop.util

/**
 * Pure Kotlin RFC 4648 Base64 encoder/decoder compatible with Android API 23+
 * and local JVM unit tests (without Robolectric stubs or java.util.Base64).
 */
object Base64Compat {
    private val STD_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray()
    private val URL_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray()

    private val DECODE_TABLE = IntArray(128) { -1 }.apply {
        for (i in STD_ALPHABET.indices) this[STD_ALPHABET[i].code] = i
        this['-'.code] = 62
        this['_'.code] = 63
    }

    fun encode(input: ByteArray): String = encodeInternal(input, STD_ALPHABET, pad = true)

    fun encodeUrlSafeNoPadding(input: ByteArray): String =
        encodeInternal(input, URL_ALPHABET, pad = false)

    fun decode(input: String, ignoreInvalid: Boolean = false): ByteArray {
        val len = input.length
        val out = ByteArray((len * 3) / 4 + 3)
        var outPos = 0
        var buffer = 0
        var bits = 0

        for (i in 0 until len) {
            val ch = input[i]
            if (ch == '=') break
            val code = ch.code
            val value = if (code < 128) DECODE_TABLE[code] else -1
            if (value < 0) {
                if (ignoreInvalid || ch.isWhitespace()) continue
                throw IllegalArgumentException("Illegal base64 character '$ch' at index $i")
            }
            buffer = (buffer shl 6) or value
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out[outPos++] = ((buffer ushr bits) and 0xFF).toByte()
            }
        }
        return out.copyOf(outPos)
    }

    private fun encodeInternal(input: ByteArray, alphabet: CharArray, pad: Boolean): String {
        if (input.isEmpty()) return ""
        val sb = StringBuilder(((input.size + 2) / 3) * 4)
        var i = 0
        while (i < input.size) {
            val b0 = input[i].toInt() and 0xFF
            val hasB1 = i + 1 < input.size
            val hasB2 = i + 2 < input.size
            val b1 = if (hasB1) input[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) input[i + 2].toInt() and 0xFF else 0

            val triple = (b0 shl 16) or (b1 shl 8) or b2
            sb.append(alphabet[(triple ushr 18) and 0x3F])
            sb.append(alphabet[(triple ushr 12) and 0x3F])
            if (hasB1) {
                sb.append(alphabet[(triple ushr 6) and 0x3F])
            } else if (pad) {
                sb.append('=')
            }
            if (hasB2) {
                sb.append(alphabet[triple and 0x3F])
            } else if (pad) {
                sb.append('=')
            }
            i += 3
        }
        return sb.toString()
    }
}
