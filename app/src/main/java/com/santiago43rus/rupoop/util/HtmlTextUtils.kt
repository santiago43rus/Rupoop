package com.santiago43rus.rupoop.util

/**
 * Zero-regex, single-pass HTML tag stripper and entity decoder optimized for hot parsing loops.
 */
object HtmlTextUtils {

    /**
     * Unescapes common HTML entities and optionally strips `<...>` tags in a single pass.
     * Avoids allocating when no `<` or `&` characters exist (other than trimming whitespace).
     */
    fun unescapeHtml(input: String, stripTags: Boolean = true): String {
        if (input.isEmpty()) return ""
        val hasTag = stripTags && input.indexOf('<') >= 0
        val hasEntity = input.indexOf('&') >= 0
        if (!hasTag && !hasEntity) {
            return input.trim()
        }

        val len = input.length
        val sb = StringBuilder(len)
        var i = 0
        var inTag = false

        while (i < len) {
            val c = input[i]
            if (stripTags && inTag) {
                if (c == '>') inTag = false
                i++
                continue
            }
            if (stripTags && c == '<') {
                inTag = true
                i++
                continue
            }
            if (c == '&') {
                val semi = input.indexOf(';', i + 1)
                if (semi > i + 1 && semi - i <= 10) {
                    val decoded = decodeEntity(input, i + 1, semi)
                    if (decoded != null) {
                        sb.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(c)
            i++
        }

        return sb.toString().trim()
    }

    /**
     * Decodes HTML entities inside an attribute value (e.g. JSON inside `data-props="..."`)
     * in a single pass without creating intermediate String copies per entity.
     */
    fun decodeEntitiesOnly(input: String): String = unescapeHtml(input, stripTags = false)

    private fun decodeEntity(src: String, start: Int, end: Int): String? {
        val len = end - start
        if (len <= 0) return null
        val first = src[start]

        // Numeric entity: &#39; or &#x27;
        if (first == '#') {
            if (len < 2) return null
            val second = src[start + 1]
            val codePoint = if (second == 'x' || second == 'X') {
                parseIntRadix(src, start + 2, end, 16)
            } else {
                parseIntRadix(src, start + 1, end, 10)
            } ?: return null
            return if (codePoint in 1..0x10FFFF) String(Character.toChars(codePoint)) else null
        }

        return when (len) {
            2 -> when {
                src.regionEquals(start, "lt") -> "<"
                src.regionEquals(start, "gt") -> ">"
                else -> null
            }
            3 -> if (src.regionEquals(start, "amp")) "&" else null
            4 -> when {
                src.regionEquals(start, "quot") -> "\""
                src.regionEquals(start, "nbsp") -> " "
                src.regionEquals(start, "apos") -> "'"
                else -> null
            }
            5 -> when {
                src.regionEquals(start, "laquo") -> "«"
                src.regionEquals(start, "raquo") -> "»"
                src.regionEquals(start, "ndash") -> "–"
                src.regionEquals(start, "mdash") -> "—"
                else -> null
            }
            else -> null
        }
    }

    private fun String.regionEquals(start: Int, target: String): Boolean {
        return regionMatches(start, target, 0, target.length, ignoreCase = false)
    }

    private fun parseIntRadix(src: String, start: Int, end: Int, radix: Int): Int? {
        if (start >= end) return null
        var result = 0
        for (i in start until end) {
            val digit = Character.digit(src[i], radix)
            if (digit < 0) return null
            result = result * radix + digit
        }
        return result
    }

    /** Parses `mm:ss` or `hh:mm:ss` into seconds with zero regex/split list allocation. */
    fun parseDurationSeconds(text: String?): Int? {
        if (text.isNullOrBlank()) return null
        val start = text.indexOfFirst { !it.isWhitespace() }
        if (start < 0) return null
        val end = text.indexOfLast { !it.isWhitespace() } + 1

        var parts = 0
        var v0 = 0
        var v1 = 0
        var v2 = 0
        var current = 0
        var hasDigit = false

        for (i in start until end) {
            val c = text[i]
            when {
                c in '0'..'9' -> {
                    current = current * 10 + (c - '0')
                    hasDigit = true
                }
                c == ':' -> {
                    if (!hasDigit) return null
                    when (parts) {
                        0 -> v0 = current
                        1 -> v1 = current
                        else -> return null
                    }
                    parts++
                    current = 0
                    hasDigit = false
                }
                else -> return null
            }
        }
        if (!hasDigit) return null
        return when (parts) {
            1 -> v0 * 60 + current
            2 -> v0 * 3600 + v1 * 60 + current
            else -> null
        }
    }
}
