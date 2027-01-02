package io.github.pushinmail.mobile.domain

internal const val MAX_REGEX_INPUT_LENGTH: Int = 8_192

private const val JS_SPACE_CLASS_CHARS =
    " \\t\\n\\r\\u000B\\u000C\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"
private const val JS_DOT_WITHOUT_S = "[^\\r\\n\\u2028\\u2029]"
private const val JS_MULTILINE_START = "(?:(?<=\\r|\\n|\\u2028|\\u2029)|\\A)"
private const val JS_MULTILINE_END = "(?=\\r|\\n|\\u2028|\\u2029|\\z)"
private const val VALID_JS_FLAGS = "dgimsuvy"

private val disallowedEscapes = setOf('Q', 'E', 'A', 'Z', 'z', 'G', 'h', 'H', 'R', 'X', 'V')

internal data class CompiledJsRegex(val regex: Regex, val sticky: Boolean) {
    fun test(input: String): Boolean {
        val bounded = if (input.length > MAX_REGEX_INPUT_LENGTH) input.substring(0, MAX_REGEX_INPUT_LENGTH) else input
        return try {
            if (sticky) regex.matchAt(bounded, 0) != null else regex.containsMatchIn(bounded)
        } catch (_: StackOverflowError) {
            false
        }
    }
}

internal data class TranslatedJsRegex(val pattern: String, val options: Set<RegexOption>, val sticky: Boolean)

internal fun compileJsRegex(body: String, flags: String): CompiledJsRegex? {
    val translated = translateJsRegex(body, flags) ?: return null
    return try {
        CompiledJsRegex(Regex(translated.pattern, translated.options), translated.sticky)
    } catch (_: RuntimeException) {
        null
    }
}

internal fun translateJsRegex(body: String, flags: String): TranslatedJsRegex? {
    val seen = mutableSetOf<Char>()
    for (flag in flags) {
        if (flag !in VALID_JS_FLAGS || !seen.add(flag)) return null
    }
    if ('u' in seen && 'v' in seen) return null

    val ignoreCase = 'i' in seen
    val multiline = 'm' in seen
    val dotAll = 's' in seen
    val unicodeMode = 'u' in seen || 'v' in seen
    val vMode = 'v' in seen
    val sticky = 'y' in seen

    val translatedBody = JsRegexTranslator(body, multiline, dotAll, unicodeMode, vMode).translate() ?: return null
    val pattern = if (ignoreCase && unicodeMode) "(?u)$translatedBody" else translatedBody
    val options = buildSet {
        if (ignoreCase) add(RegexOption.IGNORE_CASE)
        if (dotAll) add(RegexOption.DOT_MATCHES_ALL)
    }
    return TranslatedJsRegex(pattern, options, sticky)
}

private class JsRegexTranslator(
    private val source: String,
    private val multiline: Boolean,
    private val dotAll: Boolean,
    private val unicodeMode: Boolean,
    private val vMode: Boolean
) {
    private val out = StringBuilder()
    private val groupNames = mutableMapOf<String, String>()
    private var nextGroupId = 0
    private var pos = 0

    fun translate(): String? {
        while (pos < source.length) {
            val ch = source[pos]
            when (ch) {
                '\\' -> if (!translateEscapeOutsideClass()) return null
                '[' -> if (!translateCharacterClass()) return null
                '(' -> if (!translateGroupOpen()) return null
                '^' -> {
                    out.append(if (multiline) JS_MULTILINE_START else "\\A")
                    pos++
                }
                '$' -> {
                    out.append(if (multiline) JS_MULTILINE_END else "\\z")
                    pos++
                }
                '.' -> {
                    out.append(if (dotAll) "." else JS_DOT_WITHOUT_S)
                    pos++
                }
                '*', '+', '?' -> {
                    out.append(ch)
                    pos++
                    if (!checkPostfixQuantifier()) return null
                }
                '{' -> {
                    val quantifierEnd = findJsQuantifierEnd(pos)
                    out.append(if (quantifierEnd > pos) source.substring(pos, quantifierEnd) else "\\{")
                    if (quantifierEnd > pos) {
                        pos = quantifierEnd
                        if (pos < source.length && source[pos] == '+') return null
                        if (pos < source.length && source[pos] == '?') {
                            out.append('?')
                            pos++
                        }
                    } else {
                        pos++
                    }
                }
                else -> {
                    out.append(ch)
                    pos++
                }
            }
        }
        return out.toString()
    }

    private fun checkPostfixQuantifier(): Boolean {
        if (pos >= source.length) return true
        val next = source[pos]
        if (next == '+') return false
        if (next == '?') {
            out.append('?')
            pos++
        }
        return true
    }

    private fun findJsQuantifierEnd(start: Int): Int {
        var idx = start + 1
        val digitStart = idx
        while (idx < source.length && source[idx] in '0'..'9') idx++
        if (idx == digitStart || idx >= source.length) return start
        if (source[idx] == '}') return idx + 1
        if (source[idx] != ',') return start
        idx++
        while (idx < source.length && source[idx] in '0'..'9') idx++
        return if (idx < source.length && source[idx] == '}') idx + 1 else start
    }

    private fun translateGroupOpen(): Boolean {
        if (pos + 1 >= source.length || source[pos + 1] != '?') {
            out.append('(')
            pos++
            return true
        }
        if (pos + 2 >= source.length) return false
        return when (source[pos + 2]) {
            ':', '=', '!' -> {
                out.append(source, pos, pos + 3)
                pos += 3
                true
            }
            '<' -> translateAngleGroupOpen()
            else -> false
        }
    }

    private fun translateAngleGroupOpen(): Boolean {
        if (pos + 3 >= source.length) return false
        val third = source[pos + 3]
        if (third == '=' || third == '!') {
            out.append(source, pos, pos + 4)
            pos += 4
            return true
        }
        val closeIdx = source.indexOf('>', pos + 3)
        if (closeIdx <= pos + 3) return false
        val rawName = source.substring(pos + 3, closeIdx)
        val safeName = groupNames.getOrPut(rawName) { "g${nextGroupId++}" }
        out.append("(?<").append(safeName).append('>')
        pos = closeIdx + 1
        return true
    }

    private fun translateEscapeOutsideClass(): Boolean {
        if (pos + 1 >= source.length) return false
        val next = source[pos + 1]
        if (next in disallowedEscapes) return false
        return when (next) {
            's' -> {
                out.append('[').append(JS_SPACE_CLASS_CHARS).append(']')
                pos += 2
                true
            }
            'S' -> {
                out.append("[^").append(JS_SPACE_CLASS_CHARS).append(']')
                pos += 2
                true
            }
            'k' -> translateNamedBackreference()
            'u' -> translateUnicodeEscape(out)
            else -> {
                out.append('\\').append(next)
                pos += 2
                true
            }
        }
    }

    private fun translateNamedBackreference(): Boolean {
        if (pos + 2 < source.length && source[pos + 2] == '<') {
            val closeIdx = source.indexOf('>', pos + 3)
            if (closeIdx <= pos + 3) return false
            val rawName = source.substring(pos + 3, closeIdx)
            val safeName = groupNames[rawName]
            if (safeName != null) {
                out.append("\\k<").append(safeName).append('>')
                pos = closeIdx + 1
                return true
            }
            if (unicodeMode) return false
        } else if (unicodeMode) {
            return false
        }
        out.append("\\k")
        pos += 2
        return true
    }

    private fun translateUnicodeEscape(target: StringBuilder): Boolean {
        if (pos + 2 < source.length && source[pos + 2] == '{') {
            val closeIdx = source.indexOf('}', pos + 3)
            if (closeIdx <= pos + 3) return false
            val hex = source.substring(pos + 3, closeIdx)
            if (hex.any { !isHexDigit(it) }) return false
            val cp = hex.toIntOrNull(16) ?: return false
            if (cp > 0x10FFFF) return false
            target.append("\\x{").append(hex).append('}')
            pos = closeIdx + 1
            return true
        }
        target.append("\\u")
        pos += 2
        return true
    }

    private fun translateCharacterClass(): Boolean {
        val start = pos
        pos++
        val negated = pos < source.length && source[pos] == '^'
        if (negated) pos++

        if (pos >= source.length) return false
        if (source[pos] == ']') {
            pos++
            out.append(if (negated) "[\\s\\S]" else "(?!)")
            return true
        }

        if (vMode) return translateVModeClass(start)
        val inner = StringBuilder()
        var containsNegatedSpace = false
        var hasOtherTokens = false

        while (pos < source.length) {
            val ch = source[pos]
            if (ch == ']') {
                pos++
                val rawInner = inner.toString()
                if (!negated && (rawInner == "\\s\\S" || rawInner == "\\S\\s")) {
                    out.append("[\\s\\S]")
                } else if (containsNegatedSpace && hasOtherTokens) {
                    emitMixedSpaceClass(negated, rawInner)
                } else if (containsNegatedSpace) {
                    out.append(if (negated) "[$JS_SPACE_CLASS_CHARS]" else "[^$JS_SPACE_CLASS_CHARS]")
                } else {
                    out.append(if (negated) "[^" else "[").append(rawInner).append(']')
                }
                return true
            }
            if (ch == '\\') {
                if (pos + 1 >= source.length) return false
                val next = source[pos + 1]
                if (next in disallowedEscapes) return false
                when (next) {
                    's' -> {
                        if (source.startsWith("\\s\\S]", pos) || (pos >= 2 && source.startsWith("\\S\\s]", pos - 2))) {
                            inner.append("\\s")
                        } else {
                            inner.append(JS_SPACE_CLASS_CHARS)
                        }
                        hasOtherTokens = true
                        pos += 2
                    }
                    'S' -> {
                        if ((pos >= 2 && source.startsWith("\\s\\S]", pos - 2)) || source.startsWith("\\S\\s]", pos)) {
                            inner.append("\\S")
                        } else {
                            containsNegatedSpace = true
                        }
                        pos += 2
                    }
                    'b' -> {
                        inner.append("\\x08")
                        hasOtherTokens = true
                        pos += 2
                    }
                    'u' -> {
                        if (!translateUnicodeEscape(inner)) return false
                        hasOtherTokens = true
                    }
                    else -> {
                        inner.append('\\').append(next)
                        hasOtherTokens = true
                        pos += 2
                    }
                }
            } else if (ch == '[' || ch == '&') {
                inner.append('\\').append(ch)
                hasOtherTokens = true
                pos++
            } else {
                inner.append(ch)
                hasOtherTokens = true
                pos++
            }
        }
        return false
    }

    private fun emitMixedSpaceClass(negated: Boolean, rawInner: String) {
        val parts = "(?:[^$JS_SPACE_CLASS_CHARS]|[$rawInner])"
        out.append(if (negated) "(?!$parts)[\\s\\S]" else parts)
    }

    private fun translateVModeClass(start: Int): Boolean {
        pos = start
        val buf = StringBuilder()
        var depth = 0
        while (pos < source.length) {
            val ch = source[pos]
            when (ch) {
                '\\' -> {
                    if (pos + 1 >= source.length) return false
                    val next = source[pos + 1]
                    if (next in disallowedEscapes) return false
                    when (next) {
                        's' -> {
                            buf.append(JS_SPACE_CLASS_CHARS)
                            pos += 2
                        }
                        'b' -> {
                            buf.append("\\x08")
                            pos += 2
                        }
                        'u' -> if (!translateUnicodeEscape(buf)) return false
                        else -> {
                            buf.append('\\').append(next)
                            pos += 2
                        }
                    }
                }
                '[' -> {
                    depth++
                    buf.append(ch)
                    pos++
                }
                ']' -> {
                    depth--
                    buf.append(ch)
                    pos++
                    if (depth == 0) {
                        out.append(buf)
                        return true
                    }
                }
                else -> {
                    buf.append(ch)
                    pos++
                }
            }
        }
        return false
    }
}

private fun isHexDigit(ch: Char): Boolean = ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'
